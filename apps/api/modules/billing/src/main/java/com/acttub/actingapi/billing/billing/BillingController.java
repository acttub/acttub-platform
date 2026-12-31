package com.acttub.actingapi.billing.billing;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import com.acttub.actingapi.billing.billing.BillingDtos.BillingCheckout;
import com.acttub.actingapi.billing.billing.BillingDtos.BillingCheckoutRequest;
import com.acttub.actingapi.billing.billing.BillingDtos.BillingMe;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.platform.security.FixedWindowRateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "v2-billing")
@RestController
@RequestMapping("/v2/billing")
@Access(AccessLevel.PROTECTED)
class BillingController {
    private final ProStatus proStatus;
    private final CheckoutService checkouts;
    private final SubscriptionService subscriptions;
    private final AccessGate auth;
    private final FixedWindowRateLimiter limiter;

    BillingController(
            ProStatus proStatus,
            CheckoutService checkouts,
            SubscriptionService subscriptions,
            AccessGate auth,
            FixedWindowRateLimiter limiter) {
        this.proStatus = proStatus;
        this.checkouts = checkouts;
        this.subscriptions = subscriptions;
        this.auth = auth;
        this.limiter = limiter;
    }

    @Operation(summary = "Get My Billing", description = "구독 상태와 Pro 권한. 결제 기능이 닫혀 있으면 404 billing_unavailable.")
    @ApiResponse(responseCode = "200", description = "OK")
    @GetMapping("/me")
    BillingMe billingMe(HttpServletRequest request, HttpServletResponse response) {
        noStore(response);
        AuthenticatedUser user = auth.gatedUser(request);
        return proStatus.view(user.id());
    }

    @Operation(description = "일회용 카드 등록 창 주소를 만든다. 본문은 없어도 되고, 그때는 월 구독 시작이다.")
    @ApiResponse(responseCode = "200", description = "Successful Response", useReturnTypeSchema = true)
    @PostMapping("/checkout")
    BillingCheckout startBillingCheckout(@Valid @RequestBody(required = false) BillingCheckoutRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        noStore(response);
        AuthenticatedUser user = auth.gatedUser(request);
        throttle("billing-checkout:" + user.id(), 20);
        return checkouts.startCheckout(user.id(), user.guest(), body == null ? null : body.purpose(),
                body == null ? null : body.plan());
    }

    @Operation(description = "자동결제를 해지한다. 이번 기간 끝까지는 Pro 다. 구독이 없으면 409 no_subscription.")
    @ApiResponse(responseCode = "200", description = "OK")
    @PostMapping("/subscription/cancel")
    BillingMe cancelSubscription(HttpServletRequest request, HttpServletResponse response) {
        noStore(response);
        AuthenticatedUser user = auth.gatedUser(request);
        throttle("billing-change:" + user.id(), 20);
        subscriptions.cancel(user.id());
        return proStatus.view(user.id());
    }

    private void throttle(String key, int limit) {
        refuseIf(!limiter.allow(key, limit), 429, "rate limit exceeded");
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }
}
