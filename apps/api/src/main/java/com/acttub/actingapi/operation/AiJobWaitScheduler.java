package com.acttub.actingapi.operation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import com.acttub.actingapi.platform.observability.MonitoringFailures;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 집을 때가 된 AI 작업 가운데 가장 오래 기다린 시간을 지표 {@code acttub_ai_jobs_oldest_wait_seconds} 로 낸다. 작업을 집는
 * 쪽이 멈추면 실패도 나지 않아 다른 신호가 없다.
 *
 * <p>수집할 때 DB 를 묻지 않고 30초마다 읽어 둔다 — DB 연결이 모자랄 때 수집이 시간 제한을 넘겨 api 지표 전체가 끊기지 않게.
 * 읽지 못하면 앞에서 읽은 시각을 그대로 두므로 기다린 시간은 계속 는다.
 */
@Component
class AiJobWaitScheduler {
    private final PostgresAiJobLedger ledger;
    private final MonitoringFailures failures;
    private final Clock clock;
    /** 가장 오래 기다린 작업이 기다리기 시작한 시각. 없으면 {@code null}. */
    private volatile Instant waitingSince;

    AiJobWaitScheduler(PostgresAiJobLedger ledger, MonitoringFailures failures, Clock clock, MeterRegistry registry) {
        this.ledger = ledger;
        this.failures = failures;
        this.clock = clock;
        Gauge.builder("acttub.ai.jobs.oldest.wait", this, AiJobWaitScheduler::waitSeconds)
                .baseUnit("seconds")
                .description("Longest time a claimable AI job has been waiting for a worker")
                .register(registry);
    }

    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    void refresh() {
        try {
            waitingSince = ledger.oldestClaimableSince(clock.instant());
        } catch (RuntimeException failure) {
            failures.report(failure, "AiJobWaitScheduler.refresh");
        }
    }

    private double waitSeconds() {
        Instant since = waitingSince;
        return since == null ? 0 : Math.max(0, Duration.between(since, clock.instant()).toMillis() / 1000.0);
    }
}
