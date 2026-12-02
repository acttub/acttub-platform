package com.acttub.actingapi.feature.billing.domain;

import java.time.Instant;
import java.util.Optional;

import com.acttub.actingapi.feature.billing.domain.BillingRules.Status;

/**
 * 스토어 구독 하나를 우리 구독 줄의 값으로 옮긴 것.
 *
 * @param storeTransactionId 스토어의 최근 거래 ID(기록용, 유일하지 않다)
 */
public record StoreState(
        String provider,
        String productId,
        String storeTransactionId,
        Status status,
        Instant periodStart,
        Instant periodEnd,
        Instant canceledAt) {

    /**
     * RevenueCat 구독 값을 우리 상태로 옮긴다. 우리 상품이 아니거나 App Store·Play 가 아닌 출처(프로모션·웹 등)이거나,
     * 샌드박스를 받지 않는데 샌드박스 구매면 비어 있다(운영 서버가 테스트 결제로 Pro 를 열지 않게).
     *
     * <ul>
     *   <li>환불(이번 기간 시작 뒤에 알아챈 refunded_at) → expired</li>
     *   <li>기간 안: 자동 갱신 끔 → canceled(기간 끝까지 Pro), 아니면 active(결제 문제가 있어도 기간 안이면 active)</li>
     *   <li>기간 지남: 결제 유예 안 → active(유예 끝까지), 결제 문제(billing issue) → past_due(Pro 아님), 그 밖 → expired</li>
     * </ul>
     */
    public static Optional<StoreState> of(StoreSubscription sub, Instant now, boolean allowSandbox) {
        String provider = providerOf(sub.store());
        if (provider == null || !BillingRules.storeProduct(sub.productId()) || (sub.sandbox() && !allowSandbox)) {
            return Optional.empty();
        }
        Instant end = sub.expiresDate();
        boolean refunded = sub.refundedAt() != null
                && (sub.purchaseDate() == null || !sub.refundedAt().isBefore(sub.purchaseDate()));
        Status status;
        if (refunded || end == null) {
            status = Status.EXPIRED;
        } else if (end.isAfter(now)) {
            status = sub.unsubscribeDetectedAt() != null ? Status.CANCELED : Status.ACTIVE;
        } else if (sub.gracePeriodExpiresDate() != null && sub.gracePeriodExpiresDate().isAfter(now)) {
            status = Status.ACTIVE;
            end = sub.gracePeriodExpiresDate();
        } else if (sub.billingIssuesDetectedAt() != null) {
            status = Status.PAST_DUE;
        } else {
            status = Status.EXPIRED;
        }
        Instant canceledAt = status == Status.CANCELED ? sub.unsubscribeDetectedAt() : null;
        return Optional.of(new StoreState(provider, sub.productId(), sub.storeTransactionId(), status, sub.purchaseDate(), end,
                canceledAt));
    }

    /** RevenueCat store → 우리 출처. App Store·Mac App Store 는 apple, Play 는 google, 나머지는 받지 않는다. */
    private static String providerOf(String store) {
        if (store == null) {
            return null;
        }
        return switch (store.toLowerCase(java.util.Locale.ROOT)) {
            case "app_store", "mac_app_store" -> BillingRules.PROVIDER_APPLE;
            case "play_store" -> BillingRules.PROVIDER_GOOGLE;
            default -> null;
        };
    }
}
