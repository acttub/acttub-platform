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

    /**
     * 주문 ID 로 토스의 결제를 조회만 한다. 승인하지 않는다. 결과를 모르는 결제를 빌링키 없이 다시 물을 때 쓴다(SOMA-1282). 돌려준
     * {@code status} 는 토스 결제 상태(DONE·ABORTED 등)다. 조회하지 못하면(주문 없음 404 포함) 결과 모름
     * {@link PgReviewGateway.GatewayException} 이다.
     *
     * <p>기본 구현은 조회하지 못한 것으로 답해 결제를 결과 모름으로 남긴다. 실물은 {@code BillingConfiguration} 이 덮는다. 기본
     * 구현을 두는 것은 테스트의 가짜 게이트웨이(billing-model-check 의 재현 테스트 포함)가 조회 없이도 그대로 컴파일되게 하려는 것이다.
     */
    default PgReviewGateway.Approval lookup(String orderId) {
        throw new PgReviewGateway.GatewayException(PgReviewGateway.GatewayException.Outcome.UNKNOWN, "lookup_unsupported");
    }
}
