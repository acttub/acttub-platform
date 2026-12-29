package com.acttub.actingapi.billing.billing.app;

/**
 * 사람이 토스 관리자에서 처리해야 하는 결제를 팀에 알린다(Slack #사용자-문의). 알림이 실패해도 결제 흐름은 그대로다 — 구현은 예외를
 * 밖으로 던지지 않는다. 회원을 알아볼 정보(이메일·이름·회원 id)는 넘기지 않는다.
 */
public interface RefundNotifier {

    /** @param orderId 토스 주문 ID — 토스 관리자에서 이 값으로 결제를 찾는다 */
    record Refund(String orderId, long amount) {
    }

    /**
     * 환불할 결제다. 자동 환불은 하지 않는다. 승인된 결제가 구독 기간이 되지 못한 경우다 — 승인을 기다리는 사이에 탈퇴·해지·만료로
     * 구독이 끝났거나 다른 결제가 먼저 구독을 열었다({@code SubscriptionService#alertRefund}, SOMA-1284).
     */
    void refundNeeded(Refund refund);

    /** 여러 번 물어도 토스의 결과를 모르는 결제다. 사람이 승인 여부를 확인할 때까지 그 구독은 새로 결제되지 않는다. */
    void resultUnknown(Refund payment);

    RefundNotifier NONE = new RefundNotifier() {
        @Override
        public void refundNeeded(Refund refund) {
        }

        @Override
        public void resultUnknown(Refund payment) {
        }
    };
}
