package com.acttub.actingapi.platform.observability;

import java.time.Clock;
import java.time.Duration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 28일이 지난 Langfuse 기록을 한국 시간 새벽마다 지운다. 처리방침이 Langfuse 기록을 수집일로부터 최대 30일 보관한다고 적는다.
 *
 * <p>Langfuse Cloud 무료 요금제는 30일이 지난 기록을 화면과 읽기 API 에서 숨길 뿐 지우지 않고, 보관 기간 설정도 없다. 그래서 우리가
 * 지운다. 30일이 아니라 28일인 까닭은 지울 기록 id 를 읽기 API 로 찾기 때문이다. 30일을 넘긴 기록은 읽기 API 에 나오지 않아 찾지
 * 못한다. 하루 한 번 도니 이틀을 놓쳐도 따라잡는다.
 *
 * <p>기본은 꺼짐이다. 켜면 {@code LANGFUSE_HOST} 가 가리키는 Langfuse 의 기록을 되돌릴 수 없게 지우므로, 보관 기간을 약속한
 * Langfuse Cloud 를 가리킬 때 켠다.
 */
@Component
@ConditionalOnProperty(name = "LANGFUSE_RETENTION_ENABLED", havingValue = "true")
class LangfuseRetentionScheduler {
    static final Duration RETENTION = Duration.ofDays(28);
    private final LangfuseTelemetry telemetry;
    private final Clock clock;
    private final FailureReporter failures;

    LangfuseRetentionScheduler(LangfuseTelemetry telemetry, Clock clock, FailureReporter failures) {
        this.telemetry = telemetry;
        this.clock = clock;
        this.failures = failures;
    }

    @Scheduled(cron = "${LANGFUSE_RETENTION_CRON:0 50 4 * * *}", zone = "Asia/Seoul")
    void run() {
        try {
            telemetry.deleteTracesStartedBefore(clock.instant().minus(RETENTION));
        } catch (RuntimeException failure) {
            failures.report(failure, new FailureContext("LangfuseRetentionScheduler.run"));
        }
    }
}
