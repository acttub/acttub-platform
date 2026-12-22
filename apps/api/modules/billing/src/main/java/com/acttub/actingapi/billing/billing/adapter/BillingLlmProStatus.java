package com.acttub.actingapi.billing.billing.adapter;

import java.util.UUID;

import com.acttub.actingapi.billing.billing.app.SubscriptionService;
import com.acttub.actingapi.platform.observability.LlmProStatus;
import org.springframework.stereotype.Component;

/**
 * AI 호출 기록에 다는 「Pro 인가」(SOMA-1331). 결제 구독과 서버가 준 Pro 기간을 모두 Pro 로 본다(SubscriptionService.pro).
 * 코치의 스위치({@code ACTTUB_COACH_PRO})와 상관없이 구독 상태 그대로다 — 원가를 Pro 와 무료로 나눠 보는 것이 쓰임이다.
 */
@Component
class BillingLlmProStatus implements LlmProStatus {
    private final SubscriptionService subscriptions;

    BillingLlmProStatus(SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    @Override
    public boolean pro(UUID userId) {
        return subscriptions.pro(userId);
    }
}
