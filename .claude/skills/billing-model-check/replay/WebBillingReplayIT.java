package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.acttub.actingapi.billing.billing.app.RefundNotifier;
import com.acttub.actingapi.billing.billing.app.CheckoutService.Result;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 모델 검사기가 찾았던 경로를 실제 저장소 위에서 그대로 걷는다(.claude/skills/billing-model-check). 찾았던 셋은 고쳐졌고
 * (SOMA-1282·1283·1284) 단언은 고쳐진 동작이다. 카드가 바뀐 뒤의 재확인도 함께 걷는다. 새 위반이 나오면 여기에 그 경로대로 테스트를 하나 더한다.
 *
 * <p>겹침을 만드는 도구는 테스트 폴더의 {@link WebBillingInterleaving} 이다. {@code before.put("<저장소 메서드>", 고리)} 는 한 요청이 그
 * 메서드에 들어가기 직전에, {@code toss.during} 은 토스가 승인하는 중에 다른 요청을 끝까지 돌린다. 이 파일은 테스트 폴더에 복사해야 돈다.
 */
class WebBillingReplayIT extends WebBillingInterleaving {

    @Test
    @DisplayName("LedgerMatchesToss: 승인 응답을 잃은 사이 탈퇴하면, 재확인은 다시 승인하지 않고 주문 ID 로 조회해 토스의 결과를 적는다")
    void recheckWithoutKeyLooksUpTheOrder() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.during = order -> profiles.withdraw(user);
        toss.lose = true;
        assertThat(worker.runOnce()).isTrue();
        String order = toss.calls.getLast();

        clock.advance(Duration.ofMinutes(11));
        toss.lose = false;
        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.decided.get(order)).isEqualTo("charged");
        assertThat(toss.calls).filteredOn(order::equals).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT status || ' ' || effect FROM billing_payments WHERE order_id=?", String.class, order))
                .isEqualTo("done refund");
        assertThat(refunds).containsExactly(new RefundNotifier.Refund(order, 3900));
    }

    @Test
    @DisplayName("LedgerMatchesToss: 자동결제의 승인 응답을 잃은 사이 카드를 바꿔도, 재확인은 새 카드로 다시 승인하지 않고 조회로 토스의 결과를 적는다")
    void recheckAfterTheCardChangedLooksUpTheOrder() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.lose = true;
        assertThat(worker.runOnce()).isTrue();
        String order = toss.calls.getLast();
        toss.lose = false;
        assertThat(complete(open("change_card"))).isEqualTo(Result.DONE);

        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.calls).filteredOn(order::equals).hasSize(1);
        assertThat(payments("renewal", "done")).isEqualTo(1);
        assertPaidPeriodKept();
    }

    @Test
    @DisplayName("PaidIsServedOrRefunded: 스케줄러가 구독을 읽은 뒤 탈퇴하면, 결제 직전에 다시 읽어 승인을 요청하지 않는다")
    void renewalAfterWithdrawalAsksNoApproval() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        before.put("lastPayment", () -> profiles.withdraw(user));
        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.calls).hasSize(1);
        assertThat(subscription()).startsWith("expired ");
        assertThat(payments("renewal", "done")).isZero();
        assertThat(refunds).isEmpty();
    }

    @Test
    @DisplayName("PaidProKept: past_due 해지가 상태를 읽은 뒤 재시도가 성공하면, 해지는 결제된 기간을 지우지 않고 해지 예약이 된다")
    void cancelOfPastDueKeepsAPeriodPaidMeanwhile() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.decide = order -> "declined";
        worker.runOnce();
        assertThat(subscription()).startsWith("past_due ");
        clock.advance(Duration.ofDays(1).plusMinutes(1));
        toss.decide = order -> "charged";
        before.put("expire", () -> assertThat(worker.runOnce()).isTrue());
        service.cancel(user);

        assertThat(payments("renewal", "done")).isEqualTo(1);
        assertThat(subscription()).startsWith("canceled ");
        assertPaidPeriodKept();
    }

    @Test
    @DisplayName("PaidProKept: 재확인이 낡은 구독으로 markPastDue 를 쓰는 사이 점유가 지나 다른 시도가 결제돼도, 결제된 구독은 active 다")
    void staleRecheckKeepsAPaidSubscriptionActive() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.decide = order -> "declined";
        toss.lose = true;
        worker.runOnce();
        clock.advance(Duration.ofMinutes(11));
        toss.lose = false;
        toss.decide = order -> order.endsWith("-1") ? "declined" : "charged";
        before.put("markPastDue", this::anotherServerPaysAfterTheLease);
        assertThat(worker.runOnce()).isTrue();

        assertThat(payments("renewal", "done")).isEqualTo(1);
        assertThat(subscription()).startsWith("active ");
        assertPaidPeriodKept();
    }

    @Test
    @DisplayName("PaidProKept: 카드 바꾸기의 즉시 재시도가 거절을 반영하기 전에 점유가 지나 스케줄러가 결제해도, 결제된 구독은 active 다")
    void staleCardChangeRetryKeepsAPaidSubscriptionActive() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.decide = order -> "declined";
        worker.runOnce();
        clock.advance(Duration.ofDays(1).plusMinutes(1));
        String card = open("change_card");
        toss.decide = order -> order.endsWith("-2") ? "declined" : "charged";
        before.put("markPastDue", this::anotherServerPaysAfterTheLease);
        assertThat(complete(card)).isEqualTo(Result.FAILED);

        assertThat(payments("renewal", "done")).isEqualTo(1);
        assertThat(subscription()).startsWith("active ");
        assertPaidPeriodKept();
    }

    // ---- 도우미 ----

    /** 점유(5분)를 쥔 서버가 멈칫한 사이 점유가 지나 다른 서버가 같은 구독을 집어 결제한다. */
    private void anotherServerPaysAfterTheLease() {
        clock.advance(Duration.ofMinutes(6));
        assertThat(worker.runOnce()).isTrue();
    }

    private void assertPaidPeriodKept() {
        assertThat(jdbc.queryForObject("SELECT current_period_end FROM billing_subscriptions WHERE user_id=?", OffsetDateTime.class,
                user).toInstant()).isAfter(clock.instant().plus(Duration.ofDays(20)));
        assertThat(service.pro(user)).isTrue();
        assertThat(refunds).isEmpty();
    }
}
