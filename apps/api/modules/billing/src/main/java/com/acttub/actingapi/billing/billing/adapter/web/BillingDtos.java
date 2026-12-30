package com.acttub.actingapi.billing.billing.adapter.web;

import java.time.Instant;

import com.acttub.actingapi.billing.billing.app.ProStatus.View;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/** 앱 Pro 정기결제(SOMA-818) 요청·응답. 카드는 카드사 이름과 끝 네 자리만 싣는다. */
final class BillingDtos {
    private BillingDtos() {
    }

    @Schema(name = "BillingCheckoutRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record CheckoutRequest(
            @Size(max = 32) @Schema(maxLength = 32, nullable = true,
                    description = "subscribe·change_card. 생략하면 subscribe") String purpose,
            @Size(max = 32) @Schema(maxLength = 32, nullable = true,
                    description = "monthly·yearly. 생략하면 monthly(SOMA-1068)") String plan) {
    }

    @Schema(name = "BillingCheckout", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record CheckoutResponse(
            @JsonProperty("checkout_url") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String checkoutUrl,
            @JsonProperty("return_url") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String returnUrl,
            @JsonProperty("expires_at") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant expiresAt) {
    }

    @Schema(name = "BillingMe", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record MeResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"none", "active", "canceled", "past_due", "expired"}) String status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean pro,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long amount,
            @JsonProperty("period_end") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Instant periodEnd,
            @JsonProperty("next_billing_at") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
            Instant nextBillingAt,
            @JsonProperty("card_company") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
            String cardCompany,
            @JsonProperty("card_last4") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String cardLast4,
            @JsonProperty("retry_count") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int retryCount,
            @JsonProperty("limits_enforced") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean limitsEnforced,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, allowableValues = {"toss", "apple", "google"},
                    description = "결제한 곳 — 웹 토스·App Store·Play. 구독이 없으면 null") String provider,
            @JsonProperty("grant_ends_at") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                    description = "카드 없이 준 Pro 기간의 끝") Instant grantEndsAt,
            @JsonProperty("app_enabled") @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "앱의 Pro 화면과 구매 진입을 여는가") boolean appEnabled,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"monthly", "yearly"}) String plan) {

        static MeResponse of(View view) {
            return new MeResponse(view.status(), view.pro(), view.amount(), view.periodEnd(), view.nextBillingAt(),
                    view.cardCompany(), view.cardLast4(), view.retryCount(), view.limitsEnforced(), view.provider(),
                    view.grantEndsAt(), view.appEnabled(), view.plan());
        }
    }
}
