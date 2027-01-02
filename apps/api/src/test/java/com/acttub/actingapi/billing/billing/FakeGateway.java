package com.acttub.actingapi.billing.billing;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** 토스를 부르지 않는 게이트웨이. 다음 승인 결과를 차례로 넣어 둔다(비면 승인). */
class FakeGateway implements AppBillingGateway {
    final List<String> approvedOrders = new ArrayList<>();
    final List<String> idempotencyKeys = new ArrayList<>();
    final List<String> customerEmails = new ArrayList<>();
    /** 승인 요청마다 보낸 주문명과 금액(거절된 요청 포함). */
    final List<String> orderNames = new ArrayList<>();
    final List<Long> amounts = new ArrayList<>();
    String approvedAt = "2026-10-23T10:00:00+09:00";
    final Deque<RuntimeException> nextFailures = new ArrayDeque<>();
    RuntimeException issueFailure;
    int issued;
    /** 주문 ID 조회의 답. 넣지 않은 주문은 토스가 모르는 주문(404, 결과 모름)이다. */
    final java.util.Map<String, AppBillingGateway.Approval> lookups = new java.util.HashMap<>();
    final List<String> lookedUp = new ArrayList<>();

    @Override
    public AppBillingGateway.Approval lookup(String orderId) {
        lookedUp.add(orderId);
        AppBillingGateway.Approval found = lookups.get(orderId);
        if (found == null) {
            throw new AppBillingGateway.GatewayException(AppBillingGateway.GatewayException.Outcome.UNKNOWN, "NOT_FOUND_PAYMENT");
        }
        return found;
    }

    @Override
    public AppBillingGateway.IssuedKey issue(String authKey, String customerKey) {
        if (issueFailure != null) {
            throw issueFailure;
        }
        issued++;
        return new AppBillingGateway.IssuedKey("bk_secret_" + issued, "신한", "43301234****123*");
    }

    @Override
    public AppBillingGateway.Approval approve(String billingKey, String customerKey, String orderId, long amount, String orderName,
            String customerEmail, String idempotencyKey) {
        idempotencyKeys.add(idempotencyKey);
        customerEmails.add(customerEmail);
        orderNames.add(orderName);
        amounts.add(amount);
        if (!nextFailures.isEmpty()) {
            throw nextFailures.pop();
        }
        approvedOrders.add(orderId);
        return new AppBillingGateway.Approval("DONE", orderId, amount, approvedAt);
    }

    static AppBillingGateway.GatewayException rejected() {
        return new AppBillingGateway.GatewayException(AppBillingGateway.GatewayException.Outcome.REJECTED, "REJECT_CARD_COMPANY");
    }

    static AppBillingGateway.GatewayException unknown() {
        return new AppBillingGateway.GatewayException(AppBillingGateway.GatewayException.Outcome.UNKNOWN, "gateway_unreachable");
    }
}
