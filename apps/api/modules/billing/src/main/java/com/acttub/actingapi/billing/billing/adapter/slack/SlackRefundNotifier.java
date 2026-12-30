package com.acttub.actingapi.billing.billing.adapter.slack;

import com.acttub.actingapi.billing.billing.app.RefundNotifier;
import com.acttub.actingapi.integration.slack.SupportSlackChannel;
import org.springframework.stereotype.Component;

/**
 * 환불 대상 결제를 Slack 「#사용자-문의」에 올린다. 주문 ID 와 금액만 싣는다 — 회원을 알아볼 정보는 싣지 않는다. Slack 이 2xx 로
 * 받았을 때만 {@code delivered} 를 부른다.
 */
@Component
public class SlackRefundNotifier implements RefundNotifier {
    private final SupportSlackChannel channel;

    public SlackRefundNotifier(SupportSlackChannel channel) {
        this.channel = channel;
    }

    @Override
    public void refundNeeded(Refund refund, Runnable delivered) {
        if (refund == null || !channel.enabled()) {
            return;
        }
        channel.post(message(refund), "refund order=" + refund.orderId(), delivered);
    }

    static String message(Refund r) {
        return "*[결제 · 환불 대상]* 승인된 결제가 구독 기간이 되지 못했어요(탈퇴·해지·만료나 겹친 결제). 토스 관리자에서 이 주문을 환불해 주세요\n"
                + "금액 " + String.format("%,d", r.amount()) + "원 · 주문 id `" + r.orderId() + "`";
    }
}
