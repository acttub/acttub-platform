package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.acttub.actingapi.billing.billing.app.RefundNotifier;
import com.acttub.actingapi.billing.billing.app.SubscriptionService.Result;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 토스에서 승인된 결제는 구독 기간이 되고 메일이 한 통 나가거나, 구독 기간이 되지 못하면 메일 없이 환불 알림이 한 번 나간다(SOMA-1284,
 * billing-model-check 의 PaidIsServedOrRefunded). 첫 결제·자동결제·결과 모름 재확인마다 정상, 승인 대기 중 탈퇴, past_due 해지, 승인을 적은
 * 뒤 서버 멈춤을 걷는다. 첫 결제에는 past_due 가 없다.
 */
class PaidPaymentSettleIT extends WebBillingInterleaving {

    // ---- 첫 결제 ----

    @Test
    @DisplayName("첫 결제: 승인되면 그 결제의 기간으로 열리고 메일 한 통, 환불 알림은 없다")
    void firstPaymentIsServed() {
        assertThat(complete(open("subscribe"))).isEqualTo(Result.DONE);

        assertServed(toss.calls.getLast(), "active", 1);
    }

    @Test
    @DisplayName("첫 결제: 승인을 기다리는 사이 탈퇴하면 구독은 열리지 않고 환불 알림 한 번, 메일은 없다")
    void firstPaymentWithdrawnDuringApprovalIsRefunded() {
        toss.during = order -> profiles.withdraw(user);

        assertThat(complete(open("subscribe"))).isEqualTo(Result.FAILED);

        assertRefundedOnce(toss.calls.getLast());
    }

    @Test
    @DisplayName("첫 결제: 승인을 적은 바로 뒤 서버가 멈춰도 구독은 이미 열려 있고, 스케줄러가 환불 대상으로 알리지 않는다")
    void firstPaymentServerStopAfterDoneIsAlreadyServed() {
        String c1 = open("subscribe");
        stopServerBefore("displayName");
        assertThatThrownBy(() -> complete(c1)).hasMessage("server stopped");

        // 메일은 결제 결과와 따로다. 보내기 직전에 멈추면 다시 보내지 않는다.
        assertServed(toss.calls.getLast(), "active", 0);
    }

    @Test
    @DisplayName("첫 결제: 탈퇴한 결제의 승인을 적고 알리기 전에 서버가 멈추면, 10분 뒤 스케줄러가 환불 대상으로 한 번 알린다")
    void firstPaymentServerStopBeforeTheAlertIsRecovered() {
        String c1 = open("subscribe");
        toss.during = order -> profiles.withdraw(user);
        stopServerBefore("refundNeeded");
        assertThatThrownBy(() -> complete(c1)).hasMessage("server stopped");

        assertRecoveredByTheScheduler(toss.calls.getLast());
    }

    // ---- 자동결제 ----

    @Test
    @DisplayName("자동결제: 승인되면 다음 기간으로 넘어가고 메일 한 통, 환불 알림은 없다")
    void renewalIsServed() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));

        assertThat(worker.runOnce()).isTrue();

        assertServed(toss.calls.getLast(), "active", 1);
    }

    @Test
    @DisplayName("자동결제: 승인을 기다리는 사이 탈퇴하면 환불 알림 한 번, 메일은 없다")
    void renewalWithdrawnDuringApprovalIsRefunded() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.during = order -> profiles.withdraw(user);

        assertThat(worker.runOnce()).isTrue();

        assertRefundedOnce(toss.calls.getLast());
    }

    @Test
    @DisplayName("자동결제: past_due 재시도의 승인을 기다리는 사이 해지해 끝나면 환불 알림 한 번, 회원이어도 메일은 없다")
    void retryCanceledDuringApprovalIsRefunded() {
        pastDueReadyToRetry();
        toss.during = order -> service.cancel(user);

        assertThat(worker.runOnce()).isTrue();

        assertRefundedOnce(toss.calls.getLast());
    }

    @Test
    @DisplayName("자동결제: active 의 승인을 기다리는 사이 해지하면 결제된 기간 끝까지 canceled 이고 메일 한 통, 환불 알림은 없다")
    void renewalCanceledDuringApprovalIsServed() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.during = order -> service.cancel(user);

        assertThat(worker.runOnce()).isTrue();

        assertServed(toss.calls.getLast(), "canceled", 1);
        assertThat(service.pro(user)).isTrue();
    }

    @Test
    @DisplayName("자동결제: 승인을 적은 바로 뒤 서버가 멈춰도 기간은 이미 넘어갔고, 스케줄러가 다시 결제하거나 알리지 않는다")
    void renewalServerStopAfterDoneIsAlreadyServed() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        stopServerBefore("displayName");
        assertThatThrownBy(() -> worker.runOnce()).hasMessage("server stopped");

        assertServed(toss.calls.getLast(), "active", 0);
    }

    @Test
    @DisplayName("자동결제: past_due 해지로 끝난 결제의 승인을 적고 알리기 전에 서버가 멈추면, 10분 뒤 스케줄러가 한 번 알린다")
    void retryServerStopBeforeTheAlertIsRecovered() {
        pastDueReadyToRetry();
        toss.during = order -> service.cancel(user);
        stopServerBefore("refundNeeded");
        assertThatThrownBy(() -> worker.runOnce()).hasMessage("server stopped");

        assertRecoveredByTheScheduler(toss.calls.getLast());
    }

    @Test
    @DisplayName("알림을 보내고 적기 전에 서버가 멈추면, 스케줄러가 같은 주문을 한 번 더 알리고 끝낸다")
    void serverStopAfterTheAlertRepeatsItOnce() {
        pastDueReadyToRetry();
        toss.during = order -> service.cancel(user);
        stopServerBefore("markRefundAlerted");
        assertThatThrownBy(() -> worker.runOnce()).hasMessage("server stopped");
        String order = toss.calls.getLast();
        assertThat(refunds).hasSize(1);

        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isTrue();

        assertThat(refunds).extracting(RefundNotifier.Refund::orderId).containsExactly(order, order);
        assertThat(effect(order)).isEqualTo("refund");
        assertNothingLeft();
    }

    @Test
    @DisplayName("알림은 따로 나간다: Slack 이 받았다고 답하기 전에는 refund 로 적지 않고, 받은 뒤에야 적는다")
    void refundIsRecordedOnlyAfterSlackAccepts() {
        List<Runnable> inFlight = new ArrayList<>();
        slack = inFlight::add;
        pastDueReadyToRetry();
        toss.during = order -> service.cancel(user);

        assertThat(worker.runOnce()).isTrue();
        String order = toss.calls.getLast();
        assertThat(refunds).hasSize(1);
        assertThat(effect(order)).as("Slack 이 아직 답하지 않았다").isEqualTo("pending");

        inFlight.forEach(Runnable::run);

        assertThat(effect(order)).isEqualTo("refund");
        assertNothingLeft();
        assertThat(refunds).hasSize(1);
    }

    @Test
    @DisplayName("Slack 이 받지 못하면(꺼짐·거부·네트워크·5xx) pending 으로 남고, 10분 뒤 스케줄러가 다시 알려 받으면 refund 다")
    void undeliveredAlertIsRetriedByTheScheduler() {
        slack = delivered -> { };
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.during = order -> profiles.withdraw(user);

        assertThat(worker.runOnce()).isTrue();
        String order = toss.calls.getLast();
        assertThat(refunds).hasSize(1);
        assertThat(effect(order)).isEqualTo("pending");
        clock.advance(Duration.ofMinutes(5));
        assertThat(worker.runOnce()).as("10분이 지나기 전에는 다시 알리지 않는다").isFalse();

        clock.advance(Duration.ofMinutes(6));
        assertThat(worker.runOnce()).as("Slack 이 여전히 받지 못한다").isTrue();
        assertThat(effect(order)).isEqualTo("pending");

        slack = Runnable::run;
        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isTrue();

        assertThat(refunds).extracting(RefundNotifier.Refund::orderId).containsExactly(order, order, order);
        assertThat(effect(order)).isEqualTo("refund");
        assertNothingLeft();
    }

    @Test
    @DisplayName("Slack 이 받은 뒤 refund 를 적지 못해도 결제 흐름은 그대로 끝나고, 스케줄러가 같은 주문을 한 번 더 알린다")
    void recordFailureAfterDeliveryKeepsItPending() {
        pastDueReadyToRetry();
        toss.during = order -> service.cancel(user);
        before.put("markRefundAlerted", () -> {
            throw new IllegalStateException("db down");
        });

        assertThat(worker.runOnce()).isTrue();
        String order = toss.calls.getLast();
        assertThat(effect(order)).isEqualTo("pending");

        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isTrue();

        assertThat(refunds).extracting(RefundNotifier.Refund::orderId).containsExactly(order, order);
        assertThat(effect(order)).isEqualTo("refund");
        assertNothingLeft();
    }

    // ---- 결과 모름 재확인 ----

    @Test
    @DisplayName("재확인: 응답을 잃은 첫 결제가 승인으로 확인되면 구독이 열리고 메일 한 통, 환불 알림은 없다")
    void recheckedFirstPaymentIsServed() {
        String order = firstPaymentLost(() -> { });

        assertThat(worker.runOnce()).isTrue();

        assertServed(order, "active", 1);
    }

    @Test
    @DisplayName("재확인: 응답을 잃은 첫 결제를 기다리는 사이 탈퇴했으면 환불 알림 한 번, 메일은 없다")
    void recheckedFirstPaymentWithdrawnIsRefunded() {
        String order = firstPaymentLost(() -> profiles.withdraw(user));

        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.lookups).containsExactly(order);
        assertRefundedOnce(order);
    }

    @Test
    @DisplayName("재확인: 응답을 잃은 자동결제가 승인으로 확인되면 다음 기간으로 넘어가고 메일 한 통, 환불 알림은 없다")
    void recheckedRenewalIsServed() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        String order = renewalLost(() -> { });

        assertThat(worker.runOnce()).isTrue();

        assertServed(order, "active", 1);
    }

    @Test
    @DisplayName("재확인: 응답을 잃은 자동결제를 기다리는 사이 탈퇴했으면 환불 알림 한 번, 메일은 없다")
    void recheckedRenewalWithdrawnIsRefunded() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        String order = renewalLost(() -> profiles.withdraw(user));

        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.lookups).containsExactly(order);
        assertRefundedOnce(order);
    }

    @Test
    @DisplayName("재확인: 응답을 잃은 재시도를 기다리는 사이 past_due 를 해지해 끝났으면 환불 알림 한 번, 회원이어도 메일은 없다")
    void recheckedRetryCanceledIsRefunded() {
        pastDueReadyToRetry();
        String order = renewalLost(() -> service.cancel(user));

        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.lookups).containsExactly(order);
        assertRefundedOnce(order);
    }

    @Test
    @DisplayName("재확인: 승인을 적은 바로 뒤 서버가 멈춰도 기간은 이미 넘어갔고, 스케줄러가 다시 묻거나 알리지 않는다")
    void recheckServerStopAfterDoneIsAlreadyServed() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        String order = renewalLost(() -> { });
        stopServerBefore("displayName");
        assertThatThrownBy(() -> worker.runOnce()).hasMessage("server stopped");

        assertServed(order, "active", 0);
    }

    @Test
    @DisplayName("재확인: past_due 해지로 끝난 결제의 승인을 적고 알리기 전에 서버가 멈추면, 10분 뒤 스케줄러가 한 번 알린다")
    void recheckServerStopBeforeTheAlertIsRecovered() {
        pastDueReadyToRetry();
        String order = renewalLost(() -> service.cancel(user));
        stopServerBefore("refundNeeded");
        assertThatThrownBy(() -> worker.runOnce()).hasMessage("server stopped");

        assertRecoveredByTheScheduler(order);
    }

    // ---- 승인 요청 직전 ----

    @Test
    @DisplayName("스케줄러가 구독을 읽은 뒤 탈퇴하면 끝난 구독에 승인을 요청하지 않는다")
    void renewalAfterWithdrawalAsksNoApproval() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        before.put("lastPayment", () -> profiles.withdraw(user));

        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.calls).hasSize(1);
        assertThat(payments("renewal", "done") + payments("renewal", "failed") + payments("renewal", "unknown")).isZero();
        assertThat(subscription()).startsWith("expired ");
        assertThat(refunds).isEmpty();
        assertNothingLeft();
    }

    @Test
    @DisplayName("구독은 active 인데 빌링키만 없으면 토스에 묻지 않고 past_due 로 넘어가, 스케줄러가 같은 구독을 되풀이해 집지 않는다")
    void activeSubscriptionWithoutKeyBecomesPastDue() {
        subscribeActive();
        jdbc.update("UPDATE billing_subscriptions SET billing_key=NULL WHERE user_id=?", user);
        clock.advance(Duration.ofDays(31));

        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.calls).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT status || ' ' || failure_code FROM billing_payments WHERE kind='renewal'",
                String.class)).isEqualTo("failed billing_key_missing");
        assertThat(subscription()).startsWith("past_due ");
        assertThat(worker.runOnce()).isFalse();
    }

    // ---- done 과 기간 넘기기를 따로 적던 옛 서버가 남긴 결제(effect NULL) ----

    @Test
    @DisplayName("옛 서버가 done 만 적고 멈춘 자동결제는 다시 결제하지 않고 기간을 넘긴다")
    void renewalRecordedByAnOldServerIsServed() {
        String order = renewalRecordedByAnOldServer();

        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.calls).hasSize(1);
        assertThat(subscription()).startsWith("active ");
        assertPeriodIsOf(order);
        assertThat(refunds).isEmpty();
        assertNothingLeft();
    }

    @Test
    @DisplayName("옛 서버가 done 만 적고 멈춘 자동결제의 기간을 넘기기 직전에 탈퇴하면 환불 대상으로 한 번 알린다")
    void renewalRecordedByAnOldServerThenWithdrawnIsRefunded() {
        String order = renewalRecordedByAnOldServer();
        before.put("advance", () -> profiles.withdraw(user));

        assertThat(worker.runOnce()).isTrue();

        assertThat(refunds).containsExactly(new RefundNotifier.Refund(order, 3900));
        assertThat(subscription()).startsWith("expired ");
        assertNothingLeft();
    }

    // ---- 도우미 ----

    /** 자동결제가 거절돼 past_due 가 됐고 재시도할 때가 된 구독. 다음 승인은 성공한다. */
    private void pastDueReadyToRetry() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.decide = order -> "declined";
        assertThat(worker.runOnce()).isTrue();
        assertThat(subscription()).startsWith("past_due ");
        toss.decide = order -> "charged";
        clock.advance(Duration.ofDays(1).plusMinutes(1));
    }

    /** 첫 결제가 승인됐는데 응답을 잃었다. 그 사이 {@code meanwhile} 이 돌았고 재확인할 때가 됐다. */
    private String firstPaymentLost(Runnable meanwhile) {
        String c1 = open("subscribe");
        toss.during = order -> meanwhile.run();
        toss.lose = true;
        assertThat(complete(c1)).isEqualTo(Result.UNKNOWN);
        return readyToRecheck();
    }

    /** 자동결제(재시도)가 승인됐는데 응답을 잃었다. 그 사이 {@code meanwhile} 이 돌았고 재확인할 때가 됐다. */
    private String renewalLost(Runnable meanwhile) {
        toss.during = order -> meanwhile.run();
        toss.lose = true;
        assertThat(worker.runOnce()).isTrue();
        return readyToRecheck();
    }

    private String readyToRecheck() {
        toss.lose = false;
        String order = toss.calls.getLast();
        assertThat(refunds).isEmpty();
        assertThat(mailsOf(order)).isZero();
        clock.advance(Duration.ofMinutes(11));
        return order;
    }

    private String renewalRecordedByAnOldServer() {
        subscribeActive();
        String order = "sub-old-" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO billing_payments(id,subscription_id,user_id,order_id,kind,amount,status,period_start,period_end,attempt)
                SELECT gen_random_uuid(), id, user_id, ?, 'renewal', amount, 'done', current_period_end,
                    current_period_end + interval '1 month', 1
                FROM billing_subscriptions WHERE user_id=?
                """, order, user);
        clock.advance(Duration.ofDays(31));
        return order;
    }

    /** 구독 기간이 됐다: 이 결제의 기간이고, 메일은 {@code mailCount} 통이고, 환불 알림이 없고, 스케줄러가 더 할 일이 없다. */
    private void assertServed(String order, String status, int mailCount) {
        assertThat(toss.decided.get(order)).isEqualTo("charged");
        assertThat(subscription()).startsWith(status + " ");
        assertPeriodIsOf(order);
        assertThat(effect(order)).isEqualTo("served");
        assertThat(mailsOf(order)).isEqualTo(mailCount);
        assertNothingLeft();
        assertThat(refunds).isEmpty();
        assertThat(mailsOf(order)).isEqualTo(mailCount);
    }

    /** 구독은 끝난 채이고, 이 주문의 환불 알림 한 번, 메일 없음, 스케줄러가 더 할 일이 없다. */
    private void assertRefundedOnce(String order) {
        assertThat(toss.decided.get(order)).isEqualTo("charged");
        assertThat(subscription()).startsWith("expired ");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM billing_subscriptions s JOIN billing_payments p ON p.subscription_id = s.id
                WHERE p.order_id=? AND s.current_period_start = p.period_start
                """, Integer.class, order)).as("이 결제의 기간은 구독 기간이 되지 않았다").isZero();
        assertThat(effect(order)).isEqualTo("refund");
        assertNothingLeft();
        assertThat(refunds).containsExactly(new RefundNotifier.Refund(order, 3900));
        assertThat(mailsOf(order)).isZero();
    }

    /** 승인은 적혔고 알림은 나가지 않은 채 멈췄다. 10분이 지나야 스케줄러가 집어 한 번 알린다. */
    private void assertRecoveredByTheScheduler(String order) {
        assertThat(jdbc.queryForObject("SELECT status || ' ' || effect FROM billing_payments WHERE order_id=?", String.class,
                order)).isEqualTo("done pending");
        assertThat(refunds).isEmpty();
        clock.advance(Duration.ofMinutes(5));
        assertThat(worker.runOnce()).as("살아 있는 서버가 알릴 시간은 건드리지 않는다").isFalse();
        clock.advance(Duration.ofMinutes(6));
        assertThat(worker.runOnce()).isTrue();
        assertRefundedOnce(order);
    }

    private void assertNothingLeft() {
        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).as("스케줄러가 더 할 일").isFalse();
    }

    private void assertPeriodIsOf(String order) {
        assertThat(jdbc.queryForObject("""
                SELECT s.current_period_start = p.period_start AND s.current_period_end = p.period_end
                FROM billing_subscriptions s JOIN billing_payments p ON p.subscription_id = s.id WHERE p.order_id=?
                """, Boolean.class, order)).as("구독 기간이 %s 의 기간", order).isTrue();
    }

    private String effect(String order) {
        return jdbc.queryForObject("SELECT effect FROM billing_payments WHERE order_id=?", String.class, order);
    }

    private long mailsOf(String order) {
        return mails.stream().filter(mail -> mail.orderId().equals(order)).count();
    }
}
