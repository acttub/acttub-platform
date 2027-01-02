package com.acttub.actingapi.billing.billing;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.billing.billing.BillingDtos.BillingMe;
import com.acttub.actingapi.billing.billing.BillingRepository.Subscription;
import com.acttub.actingapi.billing.billing.BillingRules.Status;
import com.acttub.actingapi.coaching.coach.CoachPro;
import com.acttub.actingapi.coaching.practice.CoachingPlan;
import com.acttub.actingapi.entitlement.entitlement.Entitlements;
import com.acttub.actingapi.platform.observability.LlmProStatus;
import com.acttub.actingapi.reading.reading.ScriptPlan;
import com.acttub.actingapi.reading.reading.VoicePlan;
import org.springframework.stereotype.Service;

/**
 * 이 회원이 지금 Pro 인가, 무료 한도가 걸리는가, 화면에 보일 구독 상태는 무엇인가(SOMA-818, billing.subscription). 읽기만 한다 —
 * 카드 등록 창은 {@link CheckoutService}, 결제와 해지는 {@link SubscriptionService} 가 맡는다.
 */
@Service
class ProStatus implements Entitlements, LlmProStatus, CoachPro, CoachingPlan, ScriptPlan, VoicePlan {
    private final BillingSettings settings;
    private final BillingRepository repository;
    private final Clock clock;

    ProStatus(BillingSettings settings, BillingRepository repository, Clock clock) {
        this.settings = settings;
        this.repository = repository;
        this.clock = clock;
    }

    /** 결제 기능이 열려 있는가(웹 결제나 앱 스위치). 닫혀 있으면 아무도 Pro 가 아니다. */
    public boolean available() {
        return settings.usable();
    }

    /**
     * 이 회원에게 무료 한도가 걸리는가 — 한도 설정이 켜져 있고 Pro 가 아닐 때 true.
     * 코칭(하루 3회)·리딩 대본(3개)·대본 만들기(하루 3개, SOMA-1210) 한도만 다룬다. Pro 판정·고품질 목소리·광고는 이것과 무관하다.
     */
    @Override
    public boolean freeLimited(UUID userId) {
        return settings.limitsEnforced() && !pro(userId);
    }

    /** 앱과 웹이 화면을 가르는 구독 상태. 결제 기능이 닫혀 있으면 404 {@code billing_unavailable} 이다. */
    public BillingMe view(UUID userId) {
        refuseIf(!available(), 404, "billing_unavailable");
        Instant now = clock.instant();
        Optional<Instant> grantEnd = repository.grantEnd(userId, now);
        Optional<Subscription> found = repository.find(userId);
        if (found.isEmpty()) {
            return BillingMe.none(settings.limitsEnforced(), grantEnd.orElse(null), settings.appEnabled());
        }
        Subscription sub = found.get();
        boolean pro = BillingRules.pro(sub.status(), sub.periodEnd(), now, sub.provider()) || grantEnd.isPresent();
        // expired 인데 기간이 한 번도 없으면 카드만 등록하고 첫 결제가 안 된 것이다 — 앱에는 아직 구독이 없는 것으로 보인다.
        String status = sub.status() == Status.EXPIRED && sub.periodEnd() == null ? "none" : sub.status().db();
        Instant nextBilling = switch (sub.status()) {
            case ACTIVE -> sub.periodEnd();
            case PAST_DUE -> sub.nextRetryAt();
            case CANCELED, EXPIRED -> null;
        };
        return new BillingMe(status, pro, sub.amount(), sub.periodEnd(), nextBilling, sub.cardCompany(),
                last4(sub.cardNumber()), sub.retryCount(), settings.limitsEnforced(), sub.provider(), grantEnd.orElse(null), settings.appEnabled(),
                sub.plan().db());
    }

    /** 권한·코칭·AI 호출 기록·목소리는 무료 한도와 관계없이 결제 또는 지급된 Pro 기간만 본다. */
    @Override
    public boolean pro(UUID userId) {
        if (!available()) {
            return false;
        }
        Instant now = clock.instant();
        boolean subscribed = repository.find(userId)
                .map(sub -> BillingRules.pro(sub.status(), sub.periodEnd(), now, sub.provider()))
                .orElse(false);
        return subscribed || repository.grantEnd(userId, now).isPresent();
    }

    static String last4(String cardNumber) {
        if (cardNumber == null) {
            return null;
        }
        String trimmed = cardNumber.replace("-", "").replace(" ", "");
        return trimmed.length() < 4 ? null : trimmed.substring(trimmed.length() - 4);
    }
}
