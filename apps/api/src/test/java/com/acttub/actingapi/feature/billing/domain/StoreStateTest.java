package com.acttub.actingapi.feature.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import com.acttub.actingapi.feature.billing.domain.BillingRules.Status;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** RevenueCat 구독 값을 우리 구독 상태로 옮기는 규칙(billing.store). */
class StoreStateTest {
    static final Instant T0 = Instant.parse("2026-11-03T01:00:00Z");

    static StoreSubscription active(String store, String product, Instant expires) {
        return new StoreSubscription(store, product, T0.minus(Duration.ofDays(1)), expires, null, null, null, null, false, "tx-1");
    }

    static StoreSubscription with(StoreSubscription s, Instant grace, Instant unsubscribed, Instant billingIssue, Instant refunded) {
        return new StoreSubscription(s.store(), s.productId(), s.purchaseDate(), s.expiresDate(), grace, unsubscribed, billingIssue,
                refunded, s.sandbox(), s.storeTransactionId());
    }

    StoreState map(StoreSubscription sub) {
        return StoreState.of(sub, T0, false).orElseThrow();
    }

    @Test
    @DisplayName("상태 매핑: 기간 안 active, 자동 갱신 끔 canceled(끈 시각 기록), 환불 expired, 기간 지남 expired")
    void mapsLifecycle() {
        StoreSubscription base = active("app_store", "acttub_pro_monthly", T0.plus(Duration.ofDays(10)));
        assertThat(map(base).status()).isEqualTo(Status.ACTIVE);
        assertThat(map(base).provider()).isEqualTo("apple");
        assertThat(map(base).storeTransactionId()).isEqualTo("tx-1");

        Instant off = T0.minus(Duration.ofHours(2));
        StoreState canceled = map(with(base, null, off, null, null));
        assertThat(canceled.status()).isEqualTo(Status.CANCELED);
        assertThat(canceled.canceledAt()).isEqualTo(off);
        assertThat(canceled.periodEnd()).isEqualTo(T0.plus(Duration.ofDays(10)));

        // 이번 기간 시작 뒤에 알아챈 환불은 기간이 남아 있어도 끝이다.
        assertThat(map(with(base, null, null, null, T0.minus(Duration.ofHours(1)))).status()).isEqualTo(Status.EXPIRED);
        // 지난 기간의 환불(이번 기간 시작 전)은 지금 구독에 영향이 없다.
        assertThat(map(with(base, null, null, null, T0.minus(Duration.ofDays(40)))).status()).isEqualTo(Status.ACTIVE);

        StoreSubscription over = active("play_store", "acttub_pro_monthly", T0.minus(Duration.ofHours(1)));
        assertThat(map(over).status()).isEqualTo(Status.EXPIRED);
        assertThat(map(over).provider()).isEqualTo("google");
        assertThat(map(active("app_store", "acttub_pro_monthly", null)).status()).isEqualTo(Status.EXPIRED);
    }

    @Test
    @DisplayName("결제 문제(billing issue): 기간 안이면 active, 유예 안이면 active(유예 끝까지), 유예도 끝나면 past_due(Pro 아님)")
    void mapsBillingIssues() {
        Instant issue = T0.minus(Duration.ofDays(1));
        StoreSubscription inPeriod = with(active("app_store", "acttub_pro_monthly", T0.plus(Duration.ofDays(2))), null, null, issue, null);
        assertThat(map(inPeriod).status()).isEqualTo(Status.ACTIVE);

        Instant graceEnd = T0.plus(Duration.ofDays(3));
        StoreSubscription inGrace = with(active("play_store", "acttub_pro_monthly", T0.minus(Duration.ofDays(1))), graceEnd, null, issue,
                null);
        StoreState grace = map(inGrace);
        assertThat(grace.status()).isEqualTo(Status.ACTIVE);
        assertThat(grace.periodEnd()).isEqualTo(graceEnd);

        StoreSubscription retrying = with(active("app_store", "acttub_pro_monthly", T0.minus(Duration.ofDays(1))),
                T0.minus(Duration.ofHours(1)), null, issue, null);
        StoreState pastDue = map(retrying);
        assertThat(pastDue.status()).isEqualTo(Status.PAST_DUE);
        assertThat(BillingRules.pro(pastDue.status(), pastDue.periodEnd(), T0, pastDue.provider())).isFalse();
    }
}
