package com.acttub.actingapi.reading.reading;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.IntPredicate;

import com.acttub.actingapi.platform.observability.ExternalFailure;

/**
 * 고품질 목소리를 만드는 Fish Audio S3 Pro 엔진(cloud-voice.md 「엔진과 단계」). 줄을 조각으로 나눠 동시에 보내고, 조각마다 단계를 차례로
 * 밟는다 — 단계가 실패하거나 닫혀 있으면 다음 단계로 간다. 단계가 닫힌 시각은 이 객체의 메모리에 있다(서버를 다시 띄우면 잊는다).
 * 이은 소리는 {@link Loudness} 로 크기를 맞춰 WAV 로 낸다. 캐시·사용량·붙들기는 {@link CloudVoiceService} 가 갖는다.
 *
 * <p>실패는 셋으로 가른다. {@link Rejected} 는 엔진이 문장을 거절했다(400), {@link NotYet} 은 미리 만들 줄을 지금 무료로 만들 수
 * 없다(기다렸다 다시 본다). 그 밖의 {@link RuntimeException} 은 엔진을 쓸 수 없다(503). 줄을 끝내지 못했어도 유료로 만든 조각이 있으면
 * 이 셋 가운데 하나를 {@link VoiceChunks.Spent} 로 싸서 던진다.
 */
class VoiceEngine {
    /** 캐시 열쇠와 {@code reading_voice_cache.model} 에 쓰는 모델 이름. 바꾸면 전에 만든 저장본은 적중하지 않는다. */
    static final String MODEL = "fish-audio/s3-pro";
    /** 단계를 부를 때의 시간 제한은 기본 5초에 100자마다 3초를 더한다(200자는 11초). */
    static final Duration BASE_TIMEOUT = Duration.ofSeconds(5);
    static final Duration TIMEOUT_PER_100_CHARS = Duration.ofSeconds(3);
    /** 마감까지 남은 시간이 이보다 적으면 다음 단계를 부르지 않는다. */
    static final Duration MIN_REMAINING = Duration.ofSeconds(2);
    /** 402 와 400 이 아닌 그 밖의 4xx 로 닫아 두는 시간. */
    static final Duration CLIENT_ERROR_CLOSE = Duration.ofMinutes(10);
    /** 5xx·시간 초과·연결 실패로 닫아 두는 시간. */
    static final Duration SERVER_ERROR_CLOSE = Duration.ofMinutes(1);
    /**
     * 마지막 단계는 5xx·시간 초과·연결 실패가 이만큼 이어져야 닫는다. 뒤에 갈 단계가 없어서, 한 번에 닫으면 한 사람의 실패로 그 1분
     * 동안 모든 배우의 새 줄이 막힌다.
     */
    static final int LAST_STAGE_FAILURES = 3;

    /** 자리 → Fish 목소리({@code reference_id}). 스펙의 표와 같다. */
    static final Map<String, String> VOICES = Map.of(
            "F1", "3d31499f0e13438bbce8dcce7b7c4298", "F2", "d02108f2e6124138b39004f3efce5e52",
            "F3", "14a76e187ac64a46b99f4f6b49f885b9", "F4", "c3b8d25453d34dbab3b5e8b1b3e98d22",
            "F5", "909d2c17bfcd44d2803cf67fef9125b8", "M1", "117adf85c36c41a792662458db470777",
            "M2", "d7ec83d63be940f19abd933eb7b28816", "M3", "7e81718fea7a4eacbd0ce650e457500f",
            "M4", "2c0eeb4aaf4042d7a85843d1f6148c2c", "M5", "1faa840246094164bf4b0b0b94ae1675");

    private final List<Step> steps;
    private final Clock clock;

    /** @param stages 부를 순서대로. 비어 있으면 이 서버는 고품질 목소리를 쓰지 않는다 */
    VoiceEngine(List<VoiceStage> stages, Clock clock) {
        this.steps = stages.stream().map(Step::new).toList();
        this.clock = clock;
    }

    /** 자리(M1~M5·F1~F5)의 Fish 목소리. 모르는 자리면 {@code null}. */
    static String voice(String preset) {
        return preset == null ? null : VOICES.get(preset);
    }

    boolean configured() {
        return !steps.isEmpty();
    }

    /**
     * 줄 하나를 24kHz·16bit·mono WAV 로 만든다. 조각을 동시에 만들어 잇는다. 만든 단계는 조각들 가운데 단계 순서상 가장 뒤다.
     *
     * @param voice {@link #voice} 가 준 목소리
     * @param deadline 이 시각이 지나도록 끝나지 않을 호출은 하지 않는다
     */
    Voiced synthesize(String text, String voice, Purpose purpose, Instant deadline) {
        List<Made> parts = VoiceChunks.each(text, part -> make(part, voice, purpose, deadline), this::paid);
        byte[] wav = WavPcm.join(parts.stream().map(part -> part.pcm).toList());
        Loudness.normalize(wav, WavPcm.HEADER_BYTES, WavPcm.RATE);
        VoiceStage latest = steps.get(parts.stream().mapToInt(part -> part.step).max().orElseThrow()).stage;
        return new Voiced(wav, latest.name(), latest.model(), parts.stream().anyMatch(this::paid));
    }

    private boolean paid(Made part) {
        return steps.get(part.step).stage.paid();
    }

    /** 글 길이에 맞춘 시간 제한. */
    private static Duration timeoutFor(String text) {
        return BASE_TIMEOUT.plus(TIMEOUT_PER_100_CHARS.multipliedBy((text.length() + 99) / 100));
    }

    /** 조각 하나의 PCM 과 그것을 만든 단계의 순서. */
    private record Made(byte[] pcm, int step) {
    }

    /** 조각 하나를 단계 순서대로 만든다. */
    private Made make(String text, String voice, Purpose purpose, Instant deadline) {
        SpeechCall.Failure last = null;
        for (int at = 0; at < steps.size(); at++) {
            Step step = steps.get(at);
            Instant now = clock.instant();
            if ((purpose == Purpose.AHEAD && step.stage.paid()) || step.closedAt(now)) continue;
            Duration remaining = Duration.between(now, deadline);
            if (remaining.compareTo(MIN_REMAINING) < 0) break;
            Duration full = timeoutFor(text);
            Duration timeout = full.compareTo(remaining) < 0 ? full : remaining;
            try {
                byte[] pcm = step.stage.synthesize(text, voice, timeout);
                step.failuresInARow.set(0);
                return new Made(pcm, at);
            } catch (SpeechCall.Failure failure) {
                OnFailure rule = OnFailure.of(failure.status());
                if (rule.stops) throw new Rejected(failure);
                // 마감이 가까워 제 시간보다 짧게 준 호출의 시간 초과는 단계가 고장 났다는 뜻이 아니다.
                boolean cutShort = failure.status() == 0 && timeout.compareTo(full) < 0;
                boolean keepOpen = rule == OnFailure.UNAVAILABLE && at == steps.size() - 1
                        && (cutShort || step.failuresInARow.incrementAndGet() < LAST_STAGE_FAILURES);
                if (!keepOpen) step.closeUntil(rule.reopensAt.apply(failure, clock.instant()));
                last = failure;
            }
        }
        if (purpose == Purpose.AHEAD) throw new NotYet(last);
        throw new Exhausted(last);
    }

    /**
     * 단계 실패의 처리표(cloud-voice.md 「엔진과 단계」). 위에서부터 처음 맞는 줄을 쓴다. 멈추는 줄은 다음 단계를 부르지 않고, 나머지는
     * 이 단계를 {@code reopensAt} 까지 닫고 다음 단계로 간다.
     */
    private enum OnFailure {
        /** 한도. 응답이 알려 준 초기화 시각(어댑터가 X-RateLimit-Reset·Retry-After 를 읽는다)까지, 없으면 다음 분 0초까지. */
        RATE_LIMITED(status -> status == 429, false,
                (failure, now) -> failure.resetAt() != null ? failure.resetAt() : now.truncatedTo(ChronoUnit.MINUTES).plus(Duration.ofMinutes(1))),
        /** 엔진이 문장을 거절했다. 닫지 않는다. */
        REJECTED(status -> status == 400, true, (failure, now) -> now),
        /** 402 와 그 밖의 4xx. */
        CLIENT_ERROR(status -> status >= 400 && status < 500, false, (failure, now) -> now.plus(CLIENT_ERROR_CLOSE)),
        /** 5xx·시간 초과·연결 실패(0)와 그 밖의 상태. */
        UNAVAILABLE(status -> true, false, (failure, now) -> now.plus(SERVER_ERROR_CLOSE));

        private final IntPredicate matches;
        private final boolean stops;
        private final BiFunction<SpeechCall.Failure, Instant, Instant> reopensAt;

        OnFailure(IntPredicate matches, boolean stops, BiFunction<SpeechCall.Failure, Instant, Instant> reopensAt) {
            this.matches = matches;
            this.stops = stops;
            this.reopensAt = reopensAt;
        }

        static OnFailure of(int status) {
            return Arrays.stream(values()).filter(rule -> rule.matches.test(status)).findFirst().orElseThrow();
        }
    }

    /** 단계 하나와 그 단계의 닫힌 시각. 여러 조각·요청이 함께 쓴다. */
    private static final class Step {
        private final VoiceStage stage;
        private final AtomicReference<Instant> closedUntil = new AtomicReference<>(Instant.MIN);
        /** 성공 없이 이어진 5xx·시간 초과·연결 실패 수. 마지막 단계만 센다. */
        private final AtomicInteger failuresInARow = new AtomicInteger();

        Step(VoiceStage stage) {
            this.stage = stage;
        }

        boolean closedAt(Instant now) {
            return now.isBefore(closedUntil.get());
        }

        /** 늦은 쪽만 남긴다 — 동시에 다른 실패가 더 오래 닫았으면 그대로 둔다. */
        void closeUntil(Instant at) {
            closedUntil.accumulateAndGet(at, (current, proposed) -> proposed.isAfter(current) ? proposed : current);
        }
    }

    /** 지금 들을 줄의 조각을 어느 단계에서도 만들지 못했다. 마지막 실패가 원인이다(없으면 모든 단계가 닫혀 있었다). */
    static final class Exhausted extends RuntimeException implements ExternalFailure {
        Exhausted(SpeechCall.Failure last) {
            super("no S3 Pro stage made the chunk", last);
        }
    }

    /** 지금 들을 줄({@code NOW})은 유료 단계까지, 미리 만들 줄({@code AHEAD})은 무료 단계만 쓴다. */
    enum Purpose { NOW, AHEAD }

    /**
     * @param stage 만든 단계(cloud-voice.md 「엔진과 단계」), {@code reading_voice_cache.stage}
     * @param model 만든 단계가 부른 모델. 계량 기록에만 쓴다. 저장본의 모델 이름은 {@link #MODEL} 이다
     * @param paid 유료 단계를 쓴 조각이 있는지. 아니면 Langfuse 기록의 비용을 0 으로 적는다(SOMA-1331)
     */
    record Voiced(byte[] wav, String stage, String model, boolean paid) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Voiced voiced && Arrays.equals(wav, voiced.wav) && Objects.equals(stage, voiced.stage)
                    && Objects.equals(model, voiced.model) && paid == voiced.paid;
        }

        @Override
        public int hashCode() {
            return Objects.hash(Arrays.hashCode(wav), stage, model, paid);
        }

        @Override
        public String toString() {
            return "Voiced[" + (wav == null ? 0 : wav.length) + " bytes, stage=" + stage + ", model=" + model + ", paid=" + paid + "]";
        }
    }

    /** 엔진이 문장을 거절했다. 다음 단계를 부르지 않았고, 같은 문장은 다시 보내도 거절된다. */
    static final class Rejected extends RuntimeException {
        Rejected(Throwable cause) {
            super("voice engine rejected the line", cause);
        }
    }

    /** 미리 만들 줄인데 지금 열린 무료 단계가 없거나 모두 실패했다. 무료 단계가 열리거나 지금 들을 줄이 되면 만든다. */
    static final class NotYet extends RuntimeException {
        NotYet(Throwable cause) {
            super("no free voice stage is open now", cause);
        }
    }
}
