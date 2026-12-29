package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.acttub.actingapi.billing.billing.app.CheckoutService.Result;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 사람이 토스 관리자에서 환불한 구독은 다음 기간에 결제하지 않는다. 자동결제 직전에 앞선 결제를 토스에서 조회해 안다. */
class RenewalAfterRefundIT extends WebBillingInterleaving {

    @ParameterizedTest
    @ValueSource(strings = {"CANCELED", "PARTIAL_CANCELED"})
    @DisplayName("이번 기간의 결제를 전액이든 일부든 환불했으면 다음 기간을 결제하지 않고 구독을 끝내며 빌링키를 지운다")
    void refundedSubscriptionIsNotRenewed(String status) {
        String paid = subscribeAndReachTheRenewal();
        toss.refunded.put(paid, status);

        assertThat(worker.runOnce()).isTrue();

        assertEndedWithoutPaying(1);
    }

    @Test
    @DisplayName("자동결제가 실패해 있는 구독의 앞선 결제를 환불했으면 다시 결제하지 않고 끝낸다")
    void refundedPastDueSubscriptionIsNotRetried() {
        String paid = subscribeAndReachTheRenewal();
        toss.decide = order -> "declined";
        assertThat(worker.runOnce()).isTrue();
        assertThat(subscription()).startsWith("past_due ");
        toss.decide = order -> "charged";
        toss.refunded.put(paid, "CANCELED");

        clock.advance(Duration.ofDays(1).plusMinutes(1));
        assertThat(worker.runOnce()).isTrue();

        assertEndedWithoutPaying(2);
    }

    @Test
    @DisplayName("지난 기간의 결제를 환불한 것은 보지 않는다. 마지막 결제가 그대로면 이어서 결제한다")
    void refundOfAnEarlierPeriodDoesNotEndTheSubscription() {
        String first = subscribeAndReachTheRenewal();
        assertThat(worker.runOnce()).isTrue();
        toss.refunded.put(first, "CANCELED");

        clock.advance(Duration.ofDays(31));
        assertThat(worker.runOnce()).isTrue();

        assertThat(payments("renewal", "done")).isEqualTo(2);
        assertThat(subscription()).startsWith("active ");
    }

    @Test
    @DisplayName("환불했는지 조회하지 못하면 결제도 상태도 바꾸지 않고 미루며, 같은 주기에 다시 집지 않고 다음 주기에 결제한다")
    void renewalWaitsWhileTheLookupFails() {
        String paid = subscribeAndReachTheRenewal();
        String before = subscription();
        toss.lookupFails = true;

        assertThat(worker.runOnce()).isTrue();
        assertThat(worker.runOnce()).as("같은 주기").isFalse();

        assertThat(toss.calls).containsExactly(paid);
        assertThat(toss.lookups).containsExactly(paid);
        assertThat(payments("renewal", "unknown")).isZero();
        assertThat(subscription()).isEqualTo(before);

        toss.lookupFails = false;
        clock.advance(Duration.ofMinutes(10));
        assertThat(worker.runOnce()).isTrue();

        assertThat(payments("renewal", "done")).isEqualTo(1);
        assertThat(subscription()).startsWith("active ").isNotEqualTo(before);
    }

    @Test
    @DisplayName("past_due 의 카드를 바꿀 때 환불했는지 조회하지 못하면 새 카드만 저장하고 unknown 이며, 다음 재시도가 새 카드로 결제한다")
    void cardChangeWaitsWhileTheLookupFails() {
        subscribeAndReachTheRenewal();
        toss.decide = order -> "declined";
        assertThat(worker.runOnce()).isTrue();
        toss.decide = order -> "charged";
        toss.lookupFails = true;

        assertThat(complete(open("change_card"))).isEqualTo(Result.UNKNOWN);

        assertThat(subscription()).startsWith("past_due ");
        assertThat(toss.calls).hasSize(2);

        toss.lookupFails = false;
        clock.advance(Duration.ofDays(1).plusMinutes(1));
        assertThat(worker.runOnce()).isTrue();

        assertThat(subscription()).startsWith("active ");
        assertThat(toss.askedWith.get(toss.calls.getLast())).isEqualTo("bk_2");
    }

    /** 구독하고 기간이 끝날 때까지 기다린다. 첫 결제의 주문 ID 를 돌려준다. */
    private String subscribeAndReachTheRenewal() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        return toss.calls.getLast();
    }

    private void assertEndedWithoutPaying(int approvalsAsked) {
        assertThat(toss.calls).hasSize(approvalsAsked);
        assertThat(payments("renewal", "done") + payments("renewal", "unknown")).isZero();
        assertThat(subscription()).startsWith("expired ");
        assertThat(jdbc.queryForObject("SELECT billing_key FROM billing_subscriptions WHERE user_id=?", String.class, user)).isNull();
        assertThat(service.pro(user)).isFalse();
        assertThat(refunds).as("이미 환불한 결제는 알리지 않는다").isEmpty();
        assertThat(worker.runOnce()).isFalse();
    }
}
