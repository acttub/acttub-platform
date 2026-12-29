package com.acttub.actingapi.reading.reading.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.reading.reading.app.VoiceEngine.Purpose;
import com.acttub.actingapi.reading.reading.app.VoiceEngine.Voiced;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** S3 Pro 단계 순서와 실패 처리표(cloud-voice.md 「엔진과 단계」). 단계는 가짜, 시계는 시험이 움직인다. */
class S3ProVoiceEngineTest {
    private static final Instant START = Instant.parse("2026-12-16T03:00:30Z");
    private static final String VOICE = S3ProVoiceEngine.VOICES.get("F1");

    private final TestClock clock = new TestClock(START);

    // ── 단계 순서 ──

    @Test
    void theFirstOpenStageMakesTheLineAndLaterStagesAreNotCalled() {
        FakeStage free = stage("openrouter_free", false), fish = stage("fish_free", false), paid = stage("openrouter_paid", true);
        Voiced voiced = engine(free, fish, paid).synthesize("가지 마.", VOICE, Purpose.NOW, deadline());
        assertThat(voiced.stage()).isEqualTo("openrouter_free");
        assertThat(voiced.paid()).as("무료 단계만 썼다").isFalse();
        assertThat(free.calls).singleElement().extracting(Call::text, Call::voice).containsExactly("가지 마.", VOICE);
        assertThat(fish.calls).isEmpty();
        assertThat(paid.calls).isEmpty();
    }

    // ── 실패 처리표 ──

    @Test
    void aMinuteLimitWithoutResetTimeClosesTheStageUntilTheNextMinute() {
        FakeStage free = stage("openrouter_free", false), fish = stage("fish_free", false);
        free.answer = failingOnce(429, null);
        var engine = engine(free, fish);
        assertThat(engine.synthesize("하나", VOICE, Purpose.NOW, deadline()).stage()).isEqualTo("fish_free");

        clock.set(Instant.parse("2026-12-16T03:00:59.999Z"));
        assertThat(engine.synthesize("둘", VOICE, Purpose.NOW, deadline()).stage()).isEqualTo("fish_free");
        assertThat(free.calls).hasSize(1);

        clock.set(Instant.parse("2026-12-16T03:01:00Z"));
        assertThat(engine.synthesize("셋", VOICE, Purpose.NOW, deadline()).stage()).isEqualTo("openrouter_free");
        assertThat(free.calls).hasSize(2);
    }

    @Test
    void aDailyLimitClosesTheStageUntilTheResetTimeTheStageGave() {
        Instant reset = Instant.parse("2026-12-17T00:00:00Z");
        FakeStage free = stage("openrouter_free", false), fish = stage("fish_free", false);
        free.answer = failingOnce(429, reset);
        var engine = engine(free, fish);
        engine.synthesize("하나", VOICE, Purpose.NOW, deadline());

        clock.set(reset.minusSeconds(1));
        assertThat(engine.synthesize("둘", VOICE, Purpose.NOW, deadline()).stage()).isEqualTo("fish_free");
        clock.set(reset);
        assertThat(engine.synthesize("셋", VOICE, Purpose.NOW, deadline()).stage()).isEqualTo("openrouter_free");
        assertThat(free.calls).hasSize(2);
    }

    @Test
    void paymentRequiredAndOtherClientErrorsCloseTheStageForTenMinutes() {
        for (int status : new int[] {402, 401, 403, 404}) {
            clock.set(START);
            FakeStage free = stage("openrouter_free", false), fish = stage("fish_free", false);
            free.answer = failingOnce(status, null);
            var engine = engine(free, fish);
            assertThat(engine.synthesize("하나", VOICE, Purpose.NOW, deadline()).stage()).as("%s", status).isEqualTo("fish_free");

            clock.set(START.plus(Duration.ofMinutes(10)).minusMillis(1));
            engine.synthesize("둘", VOICE, Purpose.NOW, deadline());
            assertThat(free.calls).as("%s", status).hasSize(1);
            clock.set(START.plus(Duration.ofMinutes(10)));
            assertThat(engine.synthesize("셋", VOICE, Purpose.NOW, deadline()).stage()).as("%s", status).isEqualTo("openrouter_free");
        }
    }

    @Test
    void serverErrorsTimeoutsAndBrokenConnectionsCloseTheStageForOneMinute() {
        for (int status : new int[] {500, 503, 0}) {
            clock.set(START);
            FakeStage free = stage("openrouter_free", false), fish = stage("fish_free", false);
            free.answer = failingOnce(status, null);
            var engine = engine(free, fish);
            assertThat(engine.synthesize("하나", VOICE, Purpose.NOW, deadline()).stage()).as("%s", status).isEqualTo("fish_free");

            clock.set(START.plus(Duration.ofMinutes(1)).minusMillis(1));
            engine.synthesize("둘", VOICE, Purpose.NOW, deadline());
            assertThat(free.calls).as("%s", status).hasSize(1);
            clock.set(START.plus(Duration.ofMinutes(1)));
            assertThat(engine.synthesize("셋", VOICE, Purpose.NOW, deadline()).stage()).as("%s", status).isEqualTo("openrouter_free");
        }
    }

    @Test
    void reading_cloudVoice_theLastStageClosesOnlyAfterThreeFailuresInARow() {
        for (int status : new int[] {500, 0}) {
            clock.set(START);
            FakeStage free = stage("openrouter_free", false), paid = stage("openrouter_paid", true);
            free.answer = failingAlways(429, null);
            paid.answer = failingAlways(status, null);
            var engine = engine(free, paid);
            makeFails(engine, 2);
            paid.answer = (text, timeout) -> tone(240);
            assertThat(engine.synthesize("성공", VOICE, Purpose.NOW, deadline()).stage()).as("%s", status).isEqualTo("openrouter_paid");

            paid.answer = failingAlways(status, null);
            makeFails(engine, 3);
            assertThat(paid.calls).as("성공이 횟수를 지워 세 번 더 부른다").hasSize(6);
            makeFails(engine, 1);
            assertThat(paid.calls).as("세 번 이어지면 닫는다").hasSize(6);

            clock.advance(S3ProVoiceEngine.SERVER_ERROR_CLOSE);
            paid.answer = (text, timeout) -> tone(240);
            assertThat(engine.synthesize("다시", VOICE, Purpose.NOW, deadline()).stage()).isEqualTo("openrouter_paid");
        }
    }

    @Test
    void reading_cloudVoice_aTimeoutThatWasCutShortByTheDeadlineDoesNotCountAgainstTheLastStage() {
        FakeStage paid = stage("openrouter_paid", true);
        paid.answer = failingAlways(0, null);
        var engine = engine(paid);
        for (int i = 0; i < 5; i++) {
            // 마감이 2.5초 남아 제 시간(8초)을 받지 못한 호출이다.
            assertThatThrownBy(() -> engine.synthesize("하나", VOICE, Purpose.NOW, clock.instant().plusMillis(2_500)))
                    .isInstanceOf(S3ProVoiceEngine.Exhausted.class);
        }
        paid.answer = (text, timeout) -> tone(240);
        assertThat(engine.synthesize("둘", VOICE, Purpose.NOW, deadline()).stage()).isEqualTo("openrouter_paid");
        assertThat(paid.calls).hasSize(6);
    }

    @Test
    void reading_cloudVoice_theLastStageStillClosesAtOnceWhenPaymentIsRequired() {
        FakeStage paid = stage("openrouter_paid", true);
        paid.answer = failingAlways(402, null);
        var engine = engine(paid);
        makeFails(engine, 2);
        assertThat(paid.calls).hasSize(1);
    }

    private void makeFails(S3ProVoiceEngine engine, int times) {
        for (int i = 0; i < times; i++) {
            assertThatThrownBy(() -> engine.synthesize("하나", VOICE, Purpose.NOW, deadline())).isInstanceOf(S3ProVoiceEngine.Exhausted.class);
        }
    }

    @Test
    void aRejectedLineStopsWithoutTryingLaterStagesOrClosingTheStage() {
        FakeStage free = stage("openrouter_free", false), fish = stage("fish_free", false), paid = stage("openrouter_paid", true);
        free.answer = failingOnce(400, null);
        var engine = engine(free, fish, paid);
        assertThatThrownBy(() -> engine.synthesize("하나", VOICE, Purpose.NOW, deadline()))
                .isInstanceOf(VoiceEngine.Rejected.class)
                .hasCauseInstanceOf(VoiceStage.Failure.class);
        assertThat(fish.calls).isEmpty();
        assertThat(paid.calls).isEmpty();
        assertThat(engine.synthesize("둘", VOICE, Purpose.NOW, deadline()).stage()).as("닫지 않았다").isEqualTo("openrouter_free");
    }

    @Test
    void aLaterFailureNeverShortensAnEarlierClose() {
        Instant reset = Instant.parse("2026-12-17T00:00:00Z");
        FakeStage free = stage("openrouter_free", false), fish = stage("fish_free", false);
        AtomicInteger calls = new AtomicInteger();
        free.answer = (text, timeout) -> {
            throw calls.incrementAndGet() == 1 ? new VoiceStage.Failure(429, reset) : new VoiceStage.Failure(503, null);
        };
        var engine = engine(free, fish);
        // 두 조각이 동시에 무료 단계를 부르다 하나는 하루 한도, 하나는 5xx 를 받으면 하루 한도의 닫힘이 남는다.
        CountDownLatch both = new CountDownLatch(2);
        free.before = () -> {
            both.countDown();
            await(both);
        };
        engine.synthesize(("가".repeat(199) + ".").repeat(2), VOICE, Purpose.NOW, deadline());
        clock.set(reset.minusSeconds(1));
        assertThat(engine.synthesize("셋", VOICE, Purpose.NOW, deadline()).stage()).isEqualTo("fish_free");
        assertThat(free.calls).hasSize(2);
    }

    // ── 미리 만들 줄과 지금 들을 줄 ──

    @Test
    void aheadLinesNeverUsePaidStagesAndWaitWhenFreeStagesAreClosed() {
        FakeStage free = stage("openrouter_free", false), fish = stage("fish_free", false), paid = stage("openrouter_paid", true);
        free.answer = failingAlways(429, null);
        fish.answer = failingAlways(503, null);
        var engine = engine(free, fish, paid);
        assertThatThrownBy(() -> engine.synthesize("하나", VOICE, Purpose.AHEAD, deadline()))
                .isInstanceOf(VoiceEngine.NotYet.class)
                .cause().isInstanceOfSatisfying(VoiceStage.Failure.class, failure -> assertThat(failure.status()).isEqualTo(503));
        assertThat(paid.calls).isEmpty();

        assertThatThrownBy(() -> engine.synthesize("둘", VOICE, Purpose.AHEAD, deadline())).isInstanceOf(VoiceEngine.NotYet.class);
        assertThat(free.calls).as("닫힌 무료 단계는 다시 부르지 않는다").hasSize(1);
        assertThat(fish.calls).hasSize(1);
        assertThat(paid.calls).isEmpty();

        assertThat(engine.synthesize("셋", VOICE, Purpose.NOW, deadline()).stage()).isEqualTo("openrouter_paid");
        assertThat(paid.calls).hasSize(1);
    }

    @Test
    void aNowLineThatNoStageCanMakeFailsWithTheLastStageFailure() {
        FakeStage free = stage("openrouter_free", false), paid = stage("openrouter_paid", true);
        free.answer = failingAlways(429, null);
        paid.answer = failingAlways(402, null);
        var engine = engine(free, paid);
        assertThatThrownBy(() -> engine.synthesize("하나", VOICE, Purpose.NOW, deadline()))
                .isInstanceOf(S3ProVoiceEngine.Exhausted.class)
                .isInstanceOf(com.acttub.actingapi.platform.observability.ExternalFailure.class)
                .cause().isInstanceOfSatisfying(VoiceStage.Failure.class, failure -> assertThat(failure.status()).isEqualTo(402));
    }

    // ── 동시 수 ──

    @Test
    void fishFreeTakesFiveAtOnceAndTheSixthSkipsItWithoutClosingIt() throws Exception {
        FakeStage fish = stage("fish_free", false), paid = stage("openrouter_paid", true);
        fish.maxInFlight = 5;
        CountDownLatch fiveIn = new CountDownLatch(5);
        CountDownLatch release = new CountDownLatch(1);
        fish.before = () -> {
            fiveIn.countDown();
            await(release);
        };
        var engine = engine(fish, paid);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Voiced>> first = new java.util.ArrayList<>();
            for (int i = 0; i < 5; i++) {
                String text = "줄" + i;
                first.add(pool.submit(() -> engine.synthesize(text, VOICE, Purpose.NOW, deadline())));
            }
            assertThat(fiveIn.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(engine.synthesize("여섯째", VOICE, Purpose.NOW, deadline()).stage()).isEqualTo("openrouter_paid");
            assertThatThrownBy(() -> engine.synthesize("일곱째", VOICE, Purpose.AHEAD, deadline()))
                    .as("미리 만들 줄은 자리가 없으면 기다린다").isInstanceOf(VoiceEngine.NotYet.class);
            release.countDown();
            for (Future<Voiced> made : first) assertThat(made.get(5, TimeUnit.SECONDS).stage()).isEqualTo("fish_free");
        }
        fish.before = () -> {};
        assertThat(fish.peak.get()).isEqualTo(5);
        assertThat(engine.synthesize("여덟째", VOICE, Purpose.NOW, deadline()).stage()).as("닫지 않았다").isEqualTo("fish_free");
    }

    // ── 긴 줄 ──

    @Test
    void eachPieceOfALongLineWalksTheStagesAndTheLineRecordsTheLatestStage() {
        FakeStage free = stage("openrouter_free", false), paid = stage("openrouter_paid", true);
        free.answer = (text, timeout) -> {
            if (text.startsWith("나")) throw new VoiceStage.Failure(503, null);
            return tone(text.length() * 10);
        };
        paid.answer = (text, timeout) -> tone(text.length() * 10);
        String line = "가".repeat(199) + "." + "나".repeat(199) + "." + "다".repeat(99) + ".";
        Voiced voiced = engine(free, paid).synthesize(line, VOICE, Purpose.NOW, deadline());
        assertThat(voiced.stage()).isEqualTo("openrouter_paid");
        assertThat(voiced.paid()).as("유료 단계를 쓴 조각이 있다").isTrue();
        assertThat(paid.calls).extracting(Call::text).contains("나".repeat(199) + ".");
        assertThat(pcmBytes(voiced.wav())).as("세 조각을 모두 이었다").isEqualTo((200 + 200 + 100) * 10 * 2);
    }

    @Test
    void reading_cloudVoice_aLineThatFailsAfterAPaidPieceSaysSo() {
        FakeStage free = stage("openrouter_free", false), paid = stage("openrouter_paid", true);
        free.answer = failingAlways(503, null);
        paid.answer = (text, timeout) -> {
            if (text.startsWith("나")) throw new VoiceStage.Failure(400, null);
            return tone(240);
        };
        assertThatThrownBy(() -> engine(free, paid).synthesize("가".repeat(199) + "." + "나".repeat(100), VOICE, Purpose.NOW, deadline()))
                .isInstanceOfSatisfying(VoiceEngine.Spent.class, spent -> assertThat(spent.failure()).isInstanceOf(VoiceEngine.Rejected.class));
    }

    // ── 시간 제한 ──

    @Test
    void eachCallGetsFiveSecondsPlusThreeSecondsPerHundredChars() {
        FakeStage free = stage("openrouter_free", false);
        var engine = engine(free);
        engine.synthesize("가".repeat(100), VOICE, Purpose.NOW, deadline());
        engine.synthesize("가".repeat(101), VOICE, Purpose.NOW, deadline());
        engine.synthesize("가".repeat(200), VOICE, Purpose.NOW, deadline());
        engine.synthesize("가", VOICE, Purpose.NOW, deadline());
        assertThat(free.calls).extracting(Call::timeout)
                .containsExactly(Duration.ofSeconds(8), Duration.ofSeconds(11), Duration.ofSeconds(11), Duration.ofSeconds(8));
    }

    @Test
    void aCallNeverGetsMoreThanTheTimeLeftAndNoStageIsCalledUnderTwoSeconds() {
        FakeStage free = stage("openrouter_free", false), fish = stage("fish_free", false), paid = stage("openrouter_paid", true);
        Instant deadline = START.plusSeconds(12);
        free.answer = (text, timeout) -> {
            clock.advance(Duration.ofSeconds(7));
            throw new VoiceStage.Failure(0, null);
        };
        fish.answer = (text, timeout) -> {
            clock.advance(Duration.ofMillis(3_001));
            throw new VoiceStage.Failure(503, null);
        };
        var engine = engine(free, fish, paid);
        assertThatThrownBy(() -> engine.synthesize("가".repeat(150), VOICE, Purpose.NOW, deadline))
                .isInstanceOf(S3ProVoiceEngine.Exhausted.class);
        assertThat(free.calls).extracting(Call::timeout).containsExactly(Duration.ofSeconds(11));
        assertThat(fish.calls).extracting(Call::timeout).containsExactly(Duration.ofSeconds(5));
        assertThat(paid.calls).as("남은 시간이 2초보다 적다").isEmpty();

        clock.set(START.plus(Duration.ofHours(1)));
        assertThatThrownBy(() -> engine.synthesize("하나", VOICE, Purpose.AHEAD, clock.instant().plusMillis(1_999)))
                .isInstanceOf(VoiceEngine.NotYet.class);
        assertThat(free.calls).hasSize(1);
    }

    // ── 소리 ──

    @Test
    void theLineIsSavedAsTwentyFourKilohertzMonoWavAtMinusSixteenLufs() {
        FakeStage free = stage("openrouter_free", false);
        free.answer = (text, timeout) -> sine(0.02, 1.0);
        byte[] wav = engine(free).synthesize("하나", VOICE, Purpose.NOW, deadline()).wav();
        ByteBuffer header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        assertThat(new String(wav, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("RIFF");
        assertThat(header.getShort(22)).as("mono").isEqualTo((short) 1);
        assertThat(header.getInt(24)).as("24kHz").isEqualTo(24_000);
        assertThat(header.getShort(34)).as("16bit").isEqualTo((short) 16);
        byte[] pcm = Arrays.copyOfRange(wav, 44, wav.length);
        assertThat(Loudness.integrated(pcm, 24_000)).isCloseTo(Loudness.TARGET_LUFS, within(0.1));
    }

    // ── 목소리 표 ──

    @Test
    @Tag("docs")
    void everyPresetHasTheFishVoiceTheSpecLists() throws IOException {
        String spec = Files.readString(Path.of("../../docs/specs/reading/cloud-voice.md"), StandardCharsets.UTF_8);
        Matcher row = Pattern.compile("\\| ([FM]\\d) \\| \\S+ \\| `([0-9a-f]{32})` \\| ([FM]\\d) \\| \\S+ \\| `([0-9a-f]{32})` \\|").matcher(spec);
        Map<String, String> listed = new TreeMap<>();
        while (row.find()) {
            listed.put(row.group(1), row.group(2));
            listed.put(row.group(3), row.group(4));
        }
        assertThat(listed).hasSize(10);
        assertThat(new TreeMap<>(S3ProVoiceEngine.VOICES)).isEqualTo(listed);
        S3ProVoiceEngine engine = engine(stage("openrouter_free", false));
        assertThat(engine.voice("X9")).isNull();
        assertThat(engine.voice(null)).isNull();
        assertThat(engine.model()).isEqualTo("fish-audio/s3-pro");
    }

    // ── 도우미 ──

    private Instant deadline() {
        return clock.instant().plusSeconds(25);
    }

    private S3ProVoiceEngine engine(VoiceStage... stages) {
        return new S3ProVoiceEngine(List.of(stages), clock);
    }

    private static FakeStage stage(String name, boolean paid) {
        return new FakeStage(name, paid);
    }

    private static BiFunction<String, Duration, byte[]> failingOnce(int status, Instant resetAt) {
        AtomicInteger calls = new AtomicInteger();
        return (text, timeout) -> {
            if (calls.incrementAndGet() == 1) throw new VoiceStage.Failure(status, resetAt);
            return tone(240);
        };
    }

    private static BiFunction<String, Duration, byte[]> failingAlways(int status, Instant resetAt) {
        return (text, timeout) -> {
            throw new VoiceStage.Failure(status, resetAt);
        };
    }

    /** 고른 길이의 작은 소리(크기를 잴 수 있게 사인파). */
    private static byte[] tone(int samples) {
        return sine(0.05, samples / 24_000.0);
    }

    private static byte[] sine(double amplitude, double seconds) {
        int count = (int) Math.round(24_000 * seconds);
        ByteBuffer out = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) out.putShort((short) Math.round(amplitude * 32767 * Math.sin(2 * Math.PI * 440 * i / 24_000.0)));
        return out.array();
    }

    private static int pcmBytes(byte[] wav) {
        return wav.length - 44;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("latch timed out");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        }
    }

    record Call(String text, String voice, Duration timeout) {}

    private static final class FakeStage implements VoiceStage {
        private final String name;
        private final boolean paid;
        int maxInFlight;
        volatile Runnable before = () -> {};
        volatile BiFunction<String, Duration, byte[]> answer = (text, timeout) -> tone(240);
        final List<Call> calls = new CopyOnWriteArrayList<>();
        final AtomicInteger inFlight = new AtomicInteger();
        final AtomicInteger peak = new AtomicInteger();

        FakeStage(String name, boolean paid) {
            this.name = name;
            this.paid = paid;
        }

        public String name() { return name; }
        public boolean paid() { return paid; }
        public int maxInFlight() { return maxInFlight; }

        public byte[] synthesize(String text, String voice, Duration timeout) {
            calls.add(new Call(text, voice, timeout));
            peak.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                before.run();
                return answer.apply(text, timeout);
            } finally {
                inFlight.decrementAndGet();
            }
        }
    }

    private static final class TestClock extends Clock {
        private volatile Instant now;

        TestClock(Instant now) {
            this.now = now;
        }

        void set(Instant at) {
            now = at;
        }

        synchronized void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
