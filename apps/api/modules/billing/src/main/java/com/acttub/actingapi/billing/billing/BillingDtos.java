package com.acttub.actingapi.billing.billing;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/** 앱 Pro 정기결제(SOMA-818) 요청·응답. 카드는 카드사 이름과 끝 네 자리만 싣는다. */
final class BillingDtos {
    private BillingDtos() {
    }

    record BillingCheckoutRequest(
            @Size(max = 32) @Schema(maxLength = 32, nullable = true,
                    description = "subscribe·change_card. 생략하면 subscribe") String purpose,
            @Size(max = 32) @Schema(maxLength = 32, nullable = true,
                    description = "monthly·yearly. 생략하면 monthly(SOMA-1068)") String plan) {
    }

    record BillingCheckout(String checkoutUrl, String returnUrl, Instant expiresAt) {
    }

    /**
     * 앱이 화면을 가르는 값. status 는 none(구독 없음)·active·canceled·past_due·expired.
     *
     * @param nextBillingAt active 면 다음 결제일, past_due 면 다음 재시도, 그 밖에는 {@code null}
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record BillingMe(@Schema(allowableValues = {"none", "active", "canceled", "past_due", "expired"}) String status,
            boolean pro, long amount, @Schema(nullable = true) Instant periodEnd,
            @Schema(nullable = true) Instant nextBillingAt, @Schema(nullable = true) String cardCompany,
            @Schema(nullable = true) String cardLast4, int retryCount, boolean limitsEnforced,
            @Schema(nullable = true,
                    allowableValues = {"toss", "apple", "google"},
                    description = "결제한 곳 — 웹 토스·App Store·Play. 구독이 없으면 null")
            String provider,
            @Schema(nullable = true, description = "카드 없이 준 Pro 기간의 끝") Instant grantEndsAt,
            @Schema(description = "앱의 Pro 화면과 구매 진입을 여는가") boolean appEnabled,
            @Schema(allowableValues = {"monthly", "yearly"}) String plan) {

        static BillingMe none(boolean limitsEnforced, Instant grantEndsAt, boolean appEnabled) {
            return new BillingMe("none", grantEndsAt != null, BillingRules.AMOUNT, null, null,
                    null, null, 0, limitsEnforced, null, grantEndsAt, appEnabled, BillingRules.Plan.MONTHLY.db());
        }
    }
}
