package com.acttub.actingapi.billing.billing.app;

/**
 * 앱 Pro 정기결제(SOMA-818)가 쓰는 토스 자동결제 Port. 값 모양({@link PgReviewGateway.IssuedKey}·{@link PgReviewGateway.Approval}·
 * {@link PgReviewGateway.GatewayException})은 PG 심사 결제와 같고, 구현도 같은 {@code TossBillingGateway} 를 감싼다. 타입을
 * 따로 두는 것은 두 기능의 빈(키·스위치가 다르다)이 섞이지 않게 하려는 것이다.
 */
public interface AppBillingGateway {
    PgReviewGateway.IssuedKey issue(String authKey, String customerKey);

    /** {@code customerEmail} 은 비어도 된다. 있으면 토스가 결제내역 메일을 보낸다. */
    PgReviewGateway.Approval approve(String billingKey, String customerKey, String orderId, long amount, String orderName,
            String customerEmail, String idempotencyKey);

    /** 토스에 그 주문 ID 의 결제가 없다는 {@link #lookup} 의 코드. 승인 요청이 토스에 닿지 않은 주문이다. */
    String ORDER_NOT_FOUND = "NOT_FOUND_PAYMENT";

    /**
     * 주문 ID 로 토스의 결제를 조회만 한다. 승인하지 않는다. 돌려준 {@code status} 는 토스 결제 상태(DONE·ABORTED 등)다. 조회하지 못하면
     * 결과 모름 {@link PgReviewGateway.GatewayException} 이고, 그런 주문이 없다는 답이면 그 코드가 {@link #ORDER_NOT_FOUND} 다.
     */
    PgReviewGateway.Approval lookup(String orderId);
}
