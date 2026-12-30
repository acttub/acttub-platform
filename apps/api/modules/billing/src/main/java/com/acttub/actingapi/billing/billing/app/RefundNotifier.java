package com.acttub.actingapi.billing.billing.app;

/**
 * 사람이 환불해야 하는 결제를 팀에 알린다(Slack #사용자-문의). 자동 환불은 하지 않는다 — 알림을 받은 사람이 토스 관리자에서
 * 환불한다. 승인된 결제가 구독 기간이 되지 못한 경우다 — 승인을 기다리는 사이에 탈퇴·해지·만료로 구독이 끝났거나 다른 결제가 먼저
 * 구독을 열었다({@code SubscriptionService#alertRefund}, SOMA-1284). 알림이 실패해도 결제 흐름은 그대로다 — 구현은
 * 예외를 밖으로 던지지 않는다. 회원을 알아볼 정보(이메일·이름·회원 id)는 넘기지 않는다.
 */
public interface RefundNotifier {

    /** @param orderId 토스 주문 ID — 토스 관리자에서 이 값으로 결제를 찾는다 */
    record Refund(String orderId, long amount) {
    }

    /**
     * 알림을 보낸다. 늦게 보내도 되며, 받는 쪽(Slack)이 받았다고 확인했을 때만 {@code delivered} 를 한 번 부른다 — 다른 스레드에서
     * 부를 수 있다. 꺼져 있거나 보내지 못했으면 부르지 않으므로 결제는 알리지 못한 채(effect pending) 남아 {@link RenewalWorker} 가
     * 다시 집는다.
     */
    void refundNeeded(Refund refund, Runnable delivered);

    /** 아무 데도 보내지 않는다. 받았다고 확인하지 않으므로 알림은 남은 채로 있다. */
    RefundNotifier NONE = (refund, delivered) -> { };
}
