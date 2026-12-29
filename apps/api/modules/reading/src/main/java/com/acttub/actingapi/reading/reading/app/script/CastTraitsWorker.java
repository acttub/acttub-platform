package com.acttub.actingapi.reading.reading.app.script;

import java.io.InterruptedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.integration.llm.GeneratedText;
import com.acttub.actingapi.integration.llm.GenerationOptions;
import com.acttub.actingapi.integration.llm.OpenAiModels;
import com.acttub.actingapi.integration.llm.OpenAiStatusException;
import com.acttub.actingapi.integration.llm.TextGenerator;
import com.acttub.actingapi.platform.ledger.AiJobLedger;
import com.acttub.actingapi.platform.ledger.LeaseOwnershipException;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.LlmCall;
import com.acttub.actingapi.platform.observability.LlmPrompt;
import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.observability.LlmTelemetry;
import com.acttub.actingapi.platform.observability.LlmTokens;
import com.acttub.actingapi.platform.schema.AiJobKind;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository.Cast;
import com.acttub.actingapi.reading.reading.domain.script.CharacterTraits;
import com.acttub.actingapi.reading.reading.domain.script.LateCastTraits;
import com.acttub.actingapi.reading.reading.domain.script.ScriptSplitRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 나눠 저장한 대본에서 성별을 모르는 배역을 모델에 한 번 물어 채운다 ({@code ai_jobs} 종류 {@code script_split}, reading.script
 * 「나누기 작업」, SOMA-937). 대본은 이미 열 수 있으므로 여기서 무엇이 실패해도 대본에는 영향이 없다.
 *
 * <p>호출은 연결 실패·붐빔·서버 실패·미완료 답에 두 번까지 다시 시도하고, 그래도 안 되면 성별을 모름으로 둔다. 서버가 꺼지며 끊긴
 * 작업만 대기로 돌린다(SOMA-930).
 */
public class CastTraitsWorker {
    private static final Logger LOG = LoggerFactory.getLogger(CastTraitsWorker.class);
    static final String KIND = AiJobKind.SCRIPT_SPLIT.dbValue();
    /**
     * 선점 lease. 최악 경로는 호출 3시도×(90초+대기 3초) ≈ 4.7분이라 그 두 배를 둔다. lease 가 지나면 다른 워커가 다시 집고, 빈 칸만
     * 채우므로 두 번 돌아도 결과가 바뀌지 않는다.
     */
    static final Duration LEASE = Duration.ofMinutes(10);
    /** 모델 호출의 응답 대기. */
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(90);
    private static final GenerationOptions OPTIONS = new GenerationOptions(OpenAiModels.CHAT,
            ScriptSplitRules.REASONING_EFFORT, ScriptSplitRules.MAX_OUTPUT_TOKENS, null, null, CALL_TIMEOUT);

    private final AiJobLedger ledger;
    private final ScriptImportRepository imports;
    private final TextGenerator generator;
    private final LlmTelemetry telemetry;
    private final FailureReporter failures;
    private final Clock clock;
    /** 다시 묻기 전에 쉬는 방법. 시험에서만 바꾼다({@link #pausingWith}). */
    private Pause pause = Thread::sleep;

    /** 다시 묻기 전에 쉬기. {@link Thread#sleep(Duration)} 과 같다. */
    @FunctionalInterface
    public interface Pause {
        void sleep(Duration duration) throws InterruptedException;
    }

    public CastTraitsWorker(AiJobLedger ledger, ScriptImportRepository imports, TextGenerator generator,
            LlmTelemetry telemetry, FailureReporter failures, Clock clock) {
        this.ledger = ledger;
        this.imports = imports;
        this.generator = generator;
        this.telemetry = telemetry;
        this.failures = failures;
        this.clock = clock;
    }

    /** 시험용 — 다시 묻기 전에 실제로 자지 않게 한다. {@code CloudVoiceService} 와 같은 방식이다. */
    public CastTraitsWorker pausingWith(Pause pause) {
        this.pause = pause;
        return this;
    }

    public boolean runOnce() {
        return runOnce(clock.instant());
    }

    /** 큐에서 하나 집어 처리한다. 집을 게 없으면 거짓. */
    public boolean runOnce(Instant now) {
        UUID token = UUID.randomUUID();
        AiJobLedger.Claimed claimed = ledger.claimNext(KIND, token, LEASE, now, true);
        if (claimed == null) {
            return false;
        }
        try {
            Cast cast = imports.cast(claimed.id(), claimed.targetId());
            if (cast == null) {
                imports.cancel(claimed.id(), token, clock.instant());
                return true;
            }
            imports.fillTraits(claimed.id(), token, claimed.userId(), traits(claimed, cast), clock.instant());
        } catch (LeaseOwnershipException lost) {
            failures.report(lost, new FailureContext("CastTraitsWorker.complete", claimed.id()));
        } catch (RuntimeException failure) {
            if (cutOffByShutdown(claimed, token, failure)) {
                return true;
            }
            // 모델 호출의 실패와 쓸 수 없는 답은 바깥 의존의 실패다.
            failures.report(failure, FailureKind.EXTERNAL, new FailureContext("CastTraitsWorker.run", claimed.id()));
            try {
                ledger.fail(claimed.id(), token, "failed", clock.instant());
            } catch (LeaseOwnershipException lostWhileFailing) {
                failures.report(lostWhileFailing, new FailureContext("CastTraitsWorker.release", claimed.id()));
            }
        }
        return true;
    }

    /** 모델이 답한 배역의 성별·나이대. 성별을 모르는 배역만 그 배역의 대목으로 묻는다. */
    private Map<UUID, CharacterTraits> traits(AiJobLedger.Claimed claimed, Cast cast) {
        List<Integer> unknown = LateCastTraits.unknown(cast.draft());
        if (unknown.isEmpty()) {
            return Map.of();
        }
        Map<String, CharacterTraits> answer = LateCastTraits.parse(ask(claimed.id(), claimed.userId(), CastTraitsPrompt.INSTRUCTIONS,
                LateCastTraits.excerpt(cast.draft(), unknown)));
        Map<UUID, CharacterTraits> found = new LinkedHashMap<>();
        for (int character : unknown) {
            CharacterTraits traits = answer.get(cast.draft().characterNames().get(character));
            if (traits != null && !traits.equals(CharacterTraits.UNKNOWN)) {
                found.put(cast.characterIds().get(character), traits);
            }
        }
        return found;
    }

    /**
     * 서버가 꺼지며(스케줄러가 인터럽트) 끊긴 작업이면 실패로 닫지 않고 대기로 돌려 다음 서버가 다시 묻게 한다(SOMA-930).
     * 시도 수를 다 쓴 작업은 아무도 다시 집지 않으므로 반납하지 않고 평소처럼 실패로 닫게 둔다. 인터럽트 표시가 켜져 있으면 DB 호출이
     * 실패할 수 있어 반납하는 동안만 끈다.
     */
    private boolean cutOffByShutdown(AiJobLedger.Claimed claimed, UUID token, Throwable failure) {
        if (!causedByInterrupt(failure)) {
            return false;
        }
        if (claimed.attemptCount() >= AiJobLedger.MAX_ATTEMPTS) {
            return false;
        }
        boolean interrupted = Thread.interrupted();
        try {
            ledger.release(claimed.id(), token, "shutdown", clock.instant());
        } catch (LeaseOwnershipException lost) {
            failures.report(lost, new FailureContext("CastTraitsWorker.release", claimed.id()));
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        return true;
    }

    private static boolean causedByInterrupt(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedException || cause instanceof InterruptedIOException) {
                return true;
            }
        }
        return false;
    }

    /** 집은 워커가 죽은 뒤 lease 와 시도 수를 다 쓴 작업을 실패로 닫는다. 스케줄러가 돌 때마다 부른다. */
    public int sweep() {
        return imports.sweepExpired(clock.instant());
    }

    private String ask(UUID jobId, UUID userId, String instructions, String input) {
        RuntimeException last = null;
        for (int attempt = 0; attempt <= ScriptSplitRules.CALL_RETRIES; attempt++) {
            if (attempt > 0) {
                sleepBeforeRetry(Duration.ofSeconds(1L << (attempt - 1)));
            }
            Instant startedAt = clock.instant();
            try {
                GeneratedText generated = generator.generate(instructions, input, OPTIONS);
                record(jobId, userId, instructions, input, generated, startedAt, null);
                return generated.text();
            } catch (RuntimeException failure) {
                record(jobId, userId, instructions, input, null, startedAt, failure);
                if (!retryable(failure)) {
                    throw failure;
                }
                last = failure;
            }
        }
        throw last;
    }

    /** 비용·속도를 셀 수 있게 호출마다 로그 한 줄 — 로그에는 글을 남기지 않는다(관측 기록에는 원문이 그대로 실린다). */
    private void record(UUID jobId, UUID userId, String instructions, String input, GeneratedText generated, Instant startedAt,
            RuntimeException failure) {
        Duration took = Duration.between(startedAt, clock.instant());
        boolean metered = generated != null && generated.usage() != null;
        LOG.info("cast traits call job={} step={} model={} input_tokens={} output_tokens={} took_ms={} error={}", jobId,
                LlmStep.SCRIPT_CAST.spanName(), generated == null ? OpenAiModels.CHAT : generated.model(),
                metered ? generated.usage().prompt() : "-", metered ? generated.usage().completion() : "-",
                took.toMillis(), failure == null ? "-" : failure.getClass().getSimpleName());
        telemetry.record(new LlmCall(
                LlmStep.SCRIPT_CAST,
                jobId,
                userId,
                generated == null ? OpenAiModels.CHAT : generated.model(),
                instructions + "\n\n" + input,
                generated == null ? "" : generated.text(),
                metered ? LlmTokens.of(generated.usage().prompt(), generated.usage().completion(), generated.usage().total())
                        : LlmTokens.unknown(),
                startedAt,
                took,
                failure == null ? null : failure.getClass().getSimpleName(),
                LlmCall.metadata("operation_id", jobId.toString()))
                .withPrompt(new LlmPrompt(LlmStep.SCRIPT_CAST.spanName(), instructions)));
    }

    /** 연결 실패·붐빔·서버 실패·미완료나 빈 답은 다시 보낸다. 우리가 잘못 보낸 것(다른 4xx)은 바로 실패다. */
    private static boolean retryable(RuntimeException failure) {
        if (failure instanceof OpenAiStatusException status) {
            return status.retryable();
        }
        return true;
    }

    private void sleepBeforeRetry(Duration duration) {
        try {
            pause.sleep(duration);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("cast traits retry was interrupted", interrupted);
        }
    }
}
