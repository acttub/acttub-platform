package com.acttub.actingapi.entitlement.entitlement.app;

import java.util.UUID;

/**
 * 한 사람의 권한을 묻는 Port. 기능은 결제 도메인을 보지 않고 이것을 읽는다. 지금 답은 결제 도메인이 한다(billing 의
 * SubscriptionService.pro — 스토어·토스 구독과 서버가 준 Pro 기간을 함께 본다).
 */
public interface Entitlements {
    boolean pro(UUID userId);

    /** 아무도 Pro 가 아닌 구현 — 결제 도메인이 없을 때(테스트 등). */
    Entitlements NONE = userId -> false;
}
