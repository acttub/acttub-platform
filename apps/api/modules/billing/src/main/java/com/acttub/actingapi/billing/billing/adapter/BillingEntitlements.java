package com.acttub.actingapi.billing.billing.adapter;

import java.util.UUID;

import com.acttub.actingapi.billing.billing.app.SubscriptionService;
import com.acttub.actingapi.entitlement.entitlement.app.Entitlements;
import org.springframework.stereotype.Component;

/**
 * 권한 모듈이 묻는 「Pro 인가」의 답. 결제 기능이 꺼져 있으면 SubscriptionService 가 false 를 내므로 모두 무료로 본다.
 * 한도 강제 플래그와는 상관없다 — Pro 구독 자체만 본다.
 */
@Component
class BillingEntitlements implements Entitlements {
    private final SubscriptionService subscriptions;

    BillingEntitlements(SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    @Override
    public boolean pro(UUID userId) {
        return subscriptions.pro(userId);
    }
}
