package com.acttub.actingapi.coaching.memory.app;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.coaching.memory.domain.ActorMemoryFields;
import com.acttub.actingapi.integration.llm.TextGenerator;
import com.acttub.actingapi.platform.ledger.LeaseOwnershipException;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.LlmCall;
import com.acttub.actingapi.platform.observability.LlmPrompt;
import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.observability.LlmTelemetry;
import com.acttub.actingapi.platform.observability.LlmTokens;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 0.1.0 회차가 끝난 뒤 배우 기억을 뒤에서 갱신한다 ({@code ai_jobs} 종류 {@code memory_update}, practice.memory).
 *
 * <p>대화 응답 안에서 처리하지 않는 이유는 속도다 — 그 화면은 이미 노트를 만드느라 느린데 모델 호출을 하나 더
 * 얹으면 배우가 그만큼 더 기다린다.
 *
 * <p><b>기억 갱신이 실패해도 연습은 정상이다.</b> 그래서 실패해도 회차 상태를 건드리지 않는다.
 *
 * <p>뽑는 규칙은 {@link MemoryExtractor} 다 — 근거는 배우 발화·받아쓰기·관찰뿐이고 개인 심리를 판정하지 않는다.
 * 큐는 {@code ai_jobs}, 저장은 {@code actor_memories} 다.
 */
public class ActorMemoryUpdateWorker {
    static final Duration DEFAULT_LEASE = Duration.ofMinutes(5);
    private static final Logger LOG = LoggerFactory.getLogger(ActorMemoryUpdateWorker.class);

    private final ActorMemoryUpdates updates;
    private final MemoryExtractor extractor;
    private final TextGenerator generator;
    private final Clock clock;
    private final FailureReporter failureReporter;
    private final LlmTelemetry telemetry;
    private final CoachingProfileWriter profileWriter;

    public ActorMemoryUpdateWorker(
            ActorMemoryUpdates updates,
            MemoryExtractor extractor,
            TextGenerator generator,
            Clock clock,
            FailureReporter failureReporter,
            LlmTelemetry telemetry) {
        this(updates, extractor, generator, clock, failureReporter, telemetry, new CoachingProfileWriter());
    }

    public ActorMemoryUpdateWorker(
            ActorMemoryUpdates updates,
            MemoryExtractor extractor,
            TextGenerator generator,
            Clock clock,
            FailureReporter failureReporter,
            LlmTelemetry telemetry,
            CoachingProfileWriter profileWriter) {
        this.profileWriter = profileWriter;
        this.updates = updates;
        this.extractor = extractor;
        this.generator = generator;
        this.clock = clock;
        this.failureReporter = failureReporter;
        this.telemetry = telemetry;
    }

    public boolean runOnce() {
        return runOnce(clock.instant());
    }

    /** 말이 끊긴 열린 회차를 보는 간격. 큐를 비우는 폴(2초)마다 보지 않는다. */
    static final Duration IDLE_SWEEP_INTERVAL = Duration.ofMinutes(10);
    private volatile Instant lastIdleSweep = Instant.EPOCH;

    /**
     * 배우가 두 번 이상 답하고 떠난 열린 회차도 기억에 넣는다(SOMA-603) — 다시 말하지 않을 것을 덧붙이고, 갱신 차례면
     * 작업을 예약한다. 닫힌 회차는 대화가 닫힐 때 같은 일을 한다.
     *
     * @return 이번에 본 회차 수. 간격이 덜 찼으면 0
     */
    public int sweepIdle() {
        Instant now = clock.instant();
        if (Duration.between(lastIdleSweep, now).compareTo(IDLE_SWEEP_INTERVAL) < 0) {
            return 0;
        }
        lastIdleSweep = now;
        return sweepIdle(now);
    }

    /** 간격과 상관없이 지금 본다. */
    public int sweepIdle(Instant now) {
        List<ActorMemoryUpdates.Idle> idle = updates.idle(now);
        for (ActorMemoryUpdates.Idle round : idle) {
            try {
                updates.appendAvoid(round.userId(), round.practiceId(), now);
                updates.schedule(round.userId(), round.practiceId(), now);
            } catch (RuntimeException failure) {
                failureReporter.report(
                        failure, new FailureContext("ActorMemoryUpdateWorker.sweepIdle", round.practiceId()));
            }
        }
        return idle.size();
    }

    public int closeAbandoned() {
        return closeAbandoned(clock.instant());
    }

    /** 집은 워커가 죽은 채 시도를 다 쓴 갱신을 닫는다 — 다시 집지 않으므로 닫지 않으면 running 에 남는다. */
    public int closeAbandoned(Instant now) {
        return updates.closeAbandoned(now);
    }

    /** 큐에서 하나 집어 처리한다. 집을 게 없으면 거짓. */
    public boolean runOnce(Instant now) {
        UUID leaseToken = UUID.randomUUID();
        ActorMemoryUpdates.Claimed claimed = updates.claim(leaseToken, DEFAULT_LEASE, now);
        if (claimed == null) {
            return false;
        }
        try {
            MemoryUpdateMaterial material = updates.material(claimed.practiceId());
            updates.complete(claimed, leaseToken, extract(claimed, material), now);
        } catch (LeaseOwnershipException lost) {
            LOG.warn("기억 갱신 lease 를 잃었다: {}", claimed.jobId());
            failureReporter.report(
                    lost, new FailureContext("ActorMemoryUpdateWorker.complete", claimed.jobId()));
        } catch (RuntimeException failure) {
            // 서버가 꺼지며 스케줄러가 끊은 것은 실패가 아니다 — 보고하지 않고 대기로 돌려 다음 서버가 다시 갱신한다(SOMA-1332).
            boolean shutdown = cutOffByShutdown(failure);
            if (!shutdown) {
                LOG.warn("기억 갱신 실패: {}", claimed.jobId(), failure);
                failureReporter.report(
                        failure, new FailureContext("ActorMemoryUpdateWorker.update", claimed.jobId()));
            }
            // 인터럽트 표시가 남아 있으면 쉬는 연결이 없을 때 DB 풀이 연결을 내주지 않아 반납이 깨진다 — 반납 동안만 지운다.
            boolean interrupted = Thread.interrupted();
            try {
                // 분석과 같은 규칙이다 — 바깥 실패는 재큐이고 시도를 소진하면 sweep 이 닫는다(CONTRACT §5-7).
                // 회차 자체는 건드리지 않는다: 기억은 있으면 좋은 것이지 없다고 연습이 망가질 것은 아니다.
                updates.release(claimed.jobId(), leaseToken, shutdown ? "shutdown" : "memory_update_failed", now);
            } catch (LeaseOwnershipException lostWhileFailing) {
                LOG.warn("기억 갱신 실패 처리 중 lease 를 잃었다: {}", claimed.jobId());
                failureReporter.report(
                        lostWhileFailing,
                        new FailureContext("ActorMemoryUpdateWorker.release", claimed.jobId()));
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        return true;
    }

    /** 스케줄러가 끄며 인터럽트했다. 모델 클라이언트는 인터럽트를 예외로 감싸면서 표시를 되살린다. */
    private static boolean cutOffByShutdown(RuntimeException failure) {
        if (Thread.currentThread().isInterrupted()) {
            return true;
        }
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            // SocketTimeoutException 도 InterruptedIOException 이지만 끊긴 것이 아니라 시간 초과다 — 실패로 보고한다.
            if (cause instanceof InterruptedException
                    || (cause instanceof InterruptedIOException && !(cause instanceof SocketTimeoutException))) {
                return true;
            }
        }
        return false;
    }

    private Map<String, String> extract(ActorMemoryUpdates.Claimed claimed, MemoryUpdateMaterial material) {
        if (material == null) {
            LOG.info("기억 갱신 재료가 없다(회차가 지워졌거나 숨겨졌다): {}", claimed.jobId());
            return Map.of();
        }
        Map<String, String> written = new LinkedHashMap<>(extractor.extract(
                material,
                updates.current(material.userId(), claimed.practiceId()),
                (system, user) -> recorded(material, system, user, claimed.jobId(), "fields", MemoryExtractor.TEMPLATE),
                claimed.jobId()));
        profile(claimed, material).ifPresent(text -> written.put(ActorMemoryFields.COACHING_PROFILE, text));
        return written;
    }

    /**
     * 맞춤 코칭을 다시 쓴다(SOMA-795). 칸 갱신과 따로 실패한다 — 이게 실패해도 목표·말투 갱신은 저장한다.
     */
    private Optional<String> profile(ActorMemoryUpdates.Claimed claimed, MemoryUpdateMaterial material) {
        if (!ActorMemoryFields.contains(ActorMemoryFields.COACHING_PROFILE)) return Optional.empty();
        try {
            ProfileMaterial profile = updates.profileMaterial(material.userId(), clock.instant());
            if (profile == null) return Optional.empty();
            return profileWriter.write(profile,
                    (system, user) -> recorded(material, system, user, claimed.jobId(), "coaching_profile", CoachingProfileWriter.TEMPLATE));
        } catch (RuntimeException failure) {
            if (cutOffByShutdown(failure)) {
                // 서버가 꺼지며 끊겼다 — 여기서 삼키면 맞춤 코칭 없이 완료로 닫힌다. 바깥에서 대기로 돌린다(SOMA-1332).
                throw failure;
            }
            LOG.warn("맞춤 코칭 갱신 실패: {}", claimed.jobId(), failure);
            failureReporter.report(
                    failure, new FailureContext("ActorMemoryUpdateWorker.profile", claimed.jobId()));
            return Optional.empty();
        }
    }

    /** 기억을 뽑는 호출 한 번을 남긴다 — 람다가 이미 이음매라 추출기는 문자열만 안다. */
    private String recorded(MemoryUpdateMaterial material, String system, String user, UUID jobId, String part, LlmPrompt template) {
        Instant startedAt = Instant.now();
        try {
            var generated = generator.generate(system, user);
            telemetry.record(new LlmCall(
                    LlmStep.MEMORY_EXTRACTION,
                    material.practiceSessionId(),
                    material.userId(),
                    generated.model(),
                    system + "\n\n" + user,
                    generated.text(),
                    generated.usage() == null ? LlmTokens.unknown() : LlmTokens.of(
                            generated.usage().prompt(),
                            generated.usage().completion(),
                            generated.usage().total()),
                    startedAt,
                    Duration.between(startedAt, Instant.now()),
                    null,
                    LlmCall.metadata("blockage_kind", material.blockageKind(), "operation_id", jobId.toString(),
                            "memory_part", part))
                    .withPrompt(template));
            return generated.text();
        } catch (RuntimeException failure) {
            telemetry.record(new LlmCall(
                    LlmStep.MEMORY_EXTRACTION,
                    material.practiceSessionId(),
                    material.userId(),
                    "",
                    system + "\n\n" + user,
                    "",
                    LlmTokens.unknown(),
                    startedAt,
                    Duration.between(startedAt, Instant.now()),
                    failure.getClass().getSimpleName(),
                    LlmCall.metadata("blockage_kind", material.blockageKind(), "operation_id", jobId.toString(),
                            "memory_part", part))
                    .withPrompt(template));
            throw failure;
        }
    }
}
