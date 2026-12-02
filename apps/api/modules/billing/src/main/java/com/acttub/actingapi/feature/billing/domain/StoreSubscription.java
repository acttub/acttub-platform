package com.acttub.actingapi.feature.billing.domain;

import java.time.Instant;

/**
 * RevenueCat 고객 정보에서 우리 entitlement(기본 {@code pro})를 준 구독 하나. 시각은 모두 Instant, 없으면 null.
 *
 * @param store RevenueCat 의 store 값(app_store·mac_app_store·play_store·promotional·stripe …). 모르면 null
 * @param productId 상품 ID. Google 은 {@code 구독ID:기본요금제ID} 꼴일 수 있어 앞부분만 둔다
 * @param expiresDate 이번 기간 끝(지났을 수 있음). 평생 상품이면 null
 * @param gracePeriodExpiresDate 결제 유예 끝. 유예에 들어간 적이 없으면 null
 * @param unsubscribeDetectedAt 자동 갱신을 끈 것을 RevenueCat 이 알아챈 때. 다시 켜면 null
 * @param billingIssuesDetectedAt 결제 문제를 알아챈 때. 풀리면 null
 * @param refundedAt 환불을 알아챈 때
 */
public record StoreSubscription(
        String store,
        String productId,
        Instant purchaseDate,
        Instant expiresDate,
        Instant gracePeriodExpiresDate,
        Instant unsubscribeDetectedAt,
        Instant billingIssuesDetectedAt,
        Instant refundedAt,
        boolean sandbox,
        String storeTransactionId) {
}
