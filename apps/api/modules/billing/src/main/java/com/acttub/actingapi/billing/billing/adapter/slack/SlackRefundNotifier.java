package com.acttub.actingapi.billing.billing.adapter.slack;

import com.acttub.actingapi.billing.billing.app.RefundNotifier;
import com.acttub.actingapi.integration.slack.SupportSlackChannel;
import org.springframework.stereotype.Component;

/**
 * 환불할 결제와 결과를 모르는 결제를 Slack 「#사용자-문의」에 올린다. 주문 ID 와 금액만 싣는다 — 회원을 알아볼 정보는 싣지 않는다.
 */
@Component
public class SlackRefundNotifier implements RefundNotifier {
    private final SupportSlackChannel channel;

    public SlackRefundNotifier(SupportSlackChannel channel) {
        this.channel = channel;
    }

    @Override
    public void refundNeeded(Refund refund) {
        if (refund == null || !channel.enabled()) {
            return;
        }
        channel.post(message(refund), "refund order=" + refund.orderId());
    }

    @Override
    public void resultUnknown(Refund payment) {
        if (payment == null || !channel.enabled()) {
            return;
        }
        channel.post(unknownMessage(payment), "unknown payment order=" + payment.orderId());
    }

    static String unknownMessage(Refund p) {
        return "*[결제 · 결과 모름]* 여러 번 물었지만 토스가 승인했는지 알 수 없어요. 토스 관리자에서 이 주문을 확인해 주세요. "
                + "확인될 때까지 이 구독은 새로 결제되지 않아요\n" + orderLine(p);
    }

    private static String orderLine(Refund p) {
        return "금액 " + String.format("%,d", p.amount()) + "원 · 주문 id `" + p.orderId() + "`";
    }

    static String message(Refund r) {
        return "*[결제 · 환불 대상]* 승인된 결제가 구독 기간이 되지 못했어요(탈퇴·해지·만료나 겹친 결제). 토스 관리자에서 이 주문을 환불해 주세요\n"
                + orderLine(r);
    }
}
