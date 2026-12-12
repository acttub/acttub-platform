package com.acttub.actingapi.notification.push.adapter.sched;

import com.acttub.actingapi.notification.push.app.PushReceiptService;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.ScheduledTaskLog;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 보낸 푸시의 영수증을 15분마다 읽어 죽은 토큰을 지운다(SOMA-1238, account.notification). 기본은 켜짐이고
 * {@code PUSH_RECEIPT_CHECK_ENABLED=false} 로 끈다. 테스트는 끄고 {@link PushReceiptService#checkDue} 를 직접 부른다.
 *
 * <p>ticket 을 {@code FOR UPDATE SKIP LOCKED} 로 잡고 잡은 시각을 남기므로 여러 프로세스가 함께 돌아도 한 ticket 은 한쪽만 읽는다.
 */
@Component
@ConditionalOnProperty(name = "PUSH_RECEIPT_CHECK_ENABLED", havingValue = "true", matchIfMissing = true)
class PushReceiptScheduler {
    private final PushReceiptService receipts;
    private final FailureReporter failures;

    PushReceiptScheduler(PushReceiptService receipts, FailureReporter failures) {
        this.receipts = receipts;
        this.failures = failures;
    }

    @Scheduled(cron = "${PUSH_RECEIPT_CHECK_CRON:0 */15 * * * *}", zone = "Asia/Seoul")
    void run() {
        long started = System.nanoTime();
        int checked = 0;
        try {
            // 한 번에 1000개씩 읽는다. 밀린 묶음이 있으면 이어서 읽는다.
            for (int batch; (batch = receipts.checkDue()) > 0; checked += batch) {
            }
        } catch (RuntimeException failure) {
            failures.report(failure, new FailureContext("PushReceiptScheduler.run"));
        } finally {
            ScheduledTaskLog.drained("PushReceiptScheduler.run", checked, started);
        }
    }
}
