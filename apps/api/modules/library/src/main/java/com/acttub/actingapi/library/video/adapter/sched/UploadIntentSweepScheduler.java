package com.acttub.actingapi.library.video.adapter.sched;

import com.acttub.actingapi.library.video.app.VideoService;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.ScheduledTaskLog;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 마무리 없이 시한이 지난 올리기 예약을 닫고 미확정 객체의 삭제를 장부에 올린다 (practice.record). 주기는 60초다. 같은 일을
 * 겸하던 옛 분석 워커의 정리는 SOMA-1140 에서 지웠다.
 *
 * <p>예약을 {@code FOR UPDATE SKIP LOCKED} 로 잡고 {@code pending} 인 것만 닫으므로 여러 프로세스가 함께 돌아도 한 예약은
 * 한 번만 닫힌다.
 *
 * <p>스위치는 포스터 워커와 같이 둘이고 둘 다 켜져야 돈다. {@code ANALYSIS_WORKER_ENABLED} 는 뒤에서 도는 일을 함께 끄는
 * 스위치다 — 격리 복원 때 함께 끄는 스위치는 DEPLOY-HOME §7 2단계에 있다. {@code UPLOAD_INTENT_SWEEP_ENABLED} 는 이 일만 끈다.
 * 테스트는 후자를 전역으로 끄고 {@link VideoService#sweepExpiredIntents} 를 직접 부른다.
 */
@Component
@ConditionalOnProperty(
        name = {"ANALYSIS_WORKER_ENABLED", "UPLOAD_INTENT_SWEEP_ENABLED"},
        havingValue = "true",
        matchIfMissing = true)
class UploadIntentSweepScheduler {
    private final VideoService videos;
    private final FailureReporter failures;

    UploadIntentSweepScheduler(VideoService videos, FailureReporter failures) {
        this.videos = videos;
        this.failures = failures;
    }

    @Scheduled(fixedDelayString = "${UPLOAD_INTENT_SWEEP_INTERVAL_MS:60000}", initialDelayString = "0")
    void run() {
        long started = System.nanoTime();
        int swept = 0;
        try {
            // 한 묶음만 닫고 남은 것은 다음 주기에 닫는다. 객체를 하나씩 지우므로 이어서 비우면 예약 작업이 함께 쓰는 스레드를 붙잡는다.
            swept = videos.sweepExpiredIntents();
        } catch (RuntimeException failure) {
            failures.report(failure, new FailureContext("UploadIntentSweepScheduler.run"));
        } finally {
            ScheduledTaskLog.drained("UploadIntentSweepScheduler.run", swept, started);
        }
    }
}
