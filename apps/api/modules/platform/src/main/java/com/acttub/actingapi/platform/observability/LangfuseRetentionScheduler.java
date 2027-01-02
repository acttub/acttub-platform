package com.acttub.actingapi.platform.observability;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 28일이 지난 Langfuse 기록을 한국 시간 새벽마다 지운다. 처리방침 1.13.0까지 Langfuse 기록을 최대 30일 보관한다고 약속했다.
 * 1.14.0은 기간을 약속하지 않으므로, 옛 동의로 남긴 기록을 다 지우면 이 작업을 끈다(언제까지 켜 두는지는 {@code deploy/home/.env.example}).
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
    /** 읽기 API 는 분당 30번이다. dev·운영이 같은 시각에 돌아도 넘지 않게 쉰다. */
    private static final Duration BETWEEN_PAGES = Duration.ofSeconds(5);
    private final LangfuseTelemetry telemetry;
    private final Clock clock;
    private final FailureReporter failures;
    private final Duration betweenPages;

    @Autowired
    LangfuseRetentionScheduler(LangfuseTelemetry telemetry, Clock clock, FailureReporter failures) {
        this(telemetry, clock, failures, BETWEEN_PAGES);
    }

    LangfuseRetentionScheduler(
            LangfuseTelemetry telemetry, Clock clock, FailureReporter failures, Duration betweenPages) {
        this.telemetry = telemetry;
        this.clock = clock;
        this.failures = failures;
        this.betweenPages = betweenPages;
    }

    @Scheduled(cron = "${LANGFUSE_RETENTION_CRON:0 50 4 * * *}", zone = "Asia/Seoul")
    void run() {
        try {
            telemetry.deleteTracesStartedBefore(clock.instant().minus(RETENTION), this::rest);
        } catch (RuntimeException failure) {
            failures.report(failure, new FailureContext("LangfuseRetentionScheduler.run"));
        }
    }

    private void rest() {
        try {
            Thread.sleep(betweenPages);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Langfuse 기록 지우기가 끝나기 전에 서버가 멈춘다", stopped);
        }
    }
}
