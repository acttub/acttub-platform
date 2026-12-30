package com.acttub.actingapi.billing.billing.adapter.web;

import com.acttub.actingapi.billing.billing.adapter.web.BillingDtos.CheckoutRequest;
import com.acttub.actingapi.billing.billing.adapter.web.BillingDtos.CheckoutResponse;
import com.acttub.actingapi.billing.billing.adapter.web.BillingDtos.MeResponse;
import com.acttub.actingapi.billing.billing.app.CheckoutService;
import com.acttub.actingapi.billing.billing.app.ProStatus;
import com.acttub.actingapi.billing.billing.app.SubscriptionService;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.platform.security.FixedWindowRateLimiter;
import com.acttub.actingapi.platform.web.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 앱 ACTTUB Pro 구독(SOMA-818, billing.subscription). 결제 기능이 닫혀 있으면 모든 경로가 404
 * {@code billing_unavailable} 이고 앱은 그것으로 Pro 진입점을 숨긴다. 계약은 specs/billing/subscription.md 가 정한다.
 *
 * <ul>
 *   <li>{@code GET /v2/billing/me} — 구독 상태와 Pro 권한(앱 화면 분기용)</li>
 *   <li>{@code POST /v2/billing/checkout} {@code {purpose: subscribe|change_card, plan: monthly|yearly}} — 일회용 카드 등록 창 주소</li>
 *   <li>{@code POST /v2/billing/subscription/cancel} — 자동결제 해지(이번 기간 끝까지 Pro)</li>
 * </ul>
 */
@RestController
@RequestMapping("/v2/billing")
@Access(AccessLevel.PROTECTED)
class BillingController {
    private final ProStatus proStatus;
    private final CheckoutService checkouts;
    private final SubscriptionService subscriptions;
    private final AccessGate auth;
    private final FixedWindowRateLimiter limiter;

    BillingController(ProStatus proStatus, CheckoutService checkouts, SubscriptionService subscriptions, AccessGate auth,
            FixedWindowRateLimiter limiter) {
        this.proStatus = proStatus;
        this.checkouts = checkouts;
        this.subscriptions = subscriptions;
        this.auth = auth;
        this.limiter = limiter;
    }

    @Operation(summary = "Get My Billing", operationId = "billing_me_v2_billing_me_get", tags = "v2-billing",
            security = @SecurityRequirement(name = "HTTPBearer"),
            description = "구독 상태와 Pro 권한. 결제 기능이 닫혀 있으면 404 billing_unavailable.")
    @GetMapping("/me")
    MeResponse me(HttpServletRequest request, HttpServletResponse response) {
        noStore(response);
        AuthenticatedUser user = auth.gatedUser(request);
        return MeResponse.of(proStatus.view(user.id()));
    }

    @Operation(summary = "Start Billing Checkout", operationId = "start_billing_checkout_v2_billing_checkout_post", tags = "v2-billing",
            security = @SecurityRequirement(name = "HTTPBearer"),
            description = "일회용 카드 등록 창 주소를 만든다. 본문은 없어도 되고, 그때는 월 구독 시작이다.")
    @ApiResponse(responseCode = "200", description = "Successful Response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "422", description = "Validation Error",
            content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    @PostMapping("/checkout")
    CheckoutResponse checkout(@Valid @RequestBody(required = false) CheckoutRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        noStore(response);
        AuthenticatedUser user = auth.gatedUser(request);
        throttle("billing-checkout:" + user.id(), 20);
        CheckoutService.StartedCheckout started =
                checkouts.startCheckout(user.id(), user.guest(), body == null ? null : body.purpose(),
                        body == null ? null : body.plan());
        return new CheckoutResponse(started.checkoutUrl(), started.returnUrl(), started.expiresAt());
    }

    @Operation(summary = "Cancel Subscription", operationId = "cancel_subscription_v2_billing_subscription_cancel_post", tags = "v2-billing",
            security = @SecurityRequirement(name = "HTTPBearer"),
            description = "자동결제를 해지한다. 이번 기간 끝까지는 Pro 다. 구독이 없으면 409 no_subscription.")
    @PostMapping("/subscription/cancel")
    MeResponse cancel(HttpServletRequest request, HttpServletResponse response) {
        noStore(response);
        AuthenticatedUser user = auth.gatedUser(request);
        throttle("billing-change:" + user.id(), 20);
        subscriptions.cancel(user.id());
        return MeResponse.of(proStatus.view(user.id()));
    }

    private void throttle(String key, int limit) {
        if (!limiter.allow(key, limit)) {
            throw new ApiException(429, "rate limit exceeded");
        }
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }
}
