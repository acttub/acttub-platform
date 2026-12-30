package com.acttub.actingapi.billing.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.acttub.actingapi.billing.billing.domain.BillingRules.Plan;
import com.acttub.actingapi.billing.billing.domain.BillingRules.Status;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 결제기간·Pro 권한·스토어 상품 규칙(billing.subscription). */
class BillingRulesTest {
    static final Instant T0 = Instant.parse("2026-10-23T01:00:00Z"); // 10월 23일 10시(KST)

    @Test
    @DisplayName("31일에 시작한 기간은 다음 달 말일에 끝난다(한국 시간)")
    void monthEnd() {
        Instant jan31 = Instant.parse("2027-01-31T03:00:00Z");
        assertThat(BillingRules.nextPeriodEnd(jan31)).isEqualTo(Instant.parse("2027-02-28T03:00:00Z"));
    }

    @Test
    @DisplayName("연 기간은 한국 시간 같은 날의 다음 해 — 2월 29일은 다음 해 2월 28일")
    void yearlyPeriodEnd() {
        assertThat(Plan.YEARLY.nextPeriodEnd(Instant.parse("2026-10-23T01:00:00Z")))
                .isEqualTo(Instant.parse("2027-10-23T01:00:00Z"));
        assertThat(Plan.YEARLY.nextPeriodEnd(Instant.parse("2028-02-29T03:00:00Z")))
                .isEqualTo(Instant.parse("2029-02-28T03:00:00Z"));
        assertThat(Plan.MONTHLY.nextPeriodEnd(Instant.parse("2027-01-31T03:00:00Z")))
                .isEqualTo(Instant.parse("2027-02-28T03:00:00Z"));
    }

    @Test
    @DisplayName("Pro 권한 — active, 다시 결제를 시도하는 past_due, 기간 안의 canceled. 스토어 past_due 는 아니다")
    void proRule() {
        Instant end = T0.plusSeconds(10);
        assertThat(BillingRules.pro(Status.ACTIVE, T0.minusSeconds(1), T0)).isTrue();
        assertThat(BillingRules.pro(Status.CANCELED, end, T0)).isTrue();
        assertThat(BillingRules.pro(Status.CANCELED, T0, T0)).isFalse();
        assertThat(BillingRules.pro(Status.PAST_DUE, T0.minusSeconds(1), T0)).isTrue();
        assertThat(BillingRules.pro(Status.PAST_DUE, T0.minusSeconds(1), T0, "toss")).isTrue();
        assertThat(BillingRules.pro(Status.PAST_DUE, end, T0, "apple")).isFalse();
        assertThat(BillingRules.pro(Status.EXPIRED, end, T0)).isFalse();
    }

    @Test
    @DisplayName("스토어 상품은 월·연 둘만 받고, 장부 금액은 월 3,900원·연 32,500원이다")
    void storeProductsAndAmounts() {
        assertThat(BillingRules.storeProduct("acttub_pro_monthly")).isTrue();
        assertThat(BillingRules.storeProduct("acttub_pro_yearly")).isTrue();
        assertThat(BillingRules.storeProduct("acttub_pro_weekly")).isFalse();
        assertThat(BillingRules.storeProduct(null)).isFalse();
        assertThat(BillingRules.storeAmount("acttub_pro_monthly")).isEqualTo(3900L);
        assertThat(BillingRules.storeAmount("acttub_pro_yearly")).isEqualTo(32500L);
    }
}
