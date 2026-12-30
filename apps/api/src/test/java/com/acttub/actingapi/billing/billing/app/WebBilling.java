package com.acttub.actingapi.billing.billing.app;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

/** 결제의 세 서비스를 운영({@code BillingConfiguration})과 같게 엮은 한 벌. 테스트가 콜백, 해지, 조회를 한 손잡이로 부른다. */
public final class WebBilling {
    public final ProStatus status;
    public final SubscriptionService payments;
    public final CheckoutService checkouts;

    public WebBilling(BillingSettings settings, BillingRepository repository, AppBillingGateway gateway, BillingKeyCipher cipher,
            Clock clock, BillingMailer mailer, RefundNotifier refunds) {
        status = new ProStatus(settings, repository, clock);
        payments = new SubscriptionService(settings, repository, gateway, cipher, clock, mailer, refunds);
        checkouts = new CheckoutService(settings, repository, gateway, cipher, clock, payments);
    }

    public CheckoutService.StartedCheckout startCheckout(UUID userId, boolean guest, String purpose, String plan) {
        return checkouts.startCheckout(userId, guest, purpose, plan);
    }

    public Optional<CheckoutService.CheckoutPage> page(String state) {
        return checkouts.page(state);
    }

    public CheckoutService.Result complete(String state, String customerKey, String authKey) {
        return checkouts.complete(state, customerKey, authKey);
    }

    public CheckoutService.Result fail(String state, String gatewayCode) {
        return checkouts.fail(state, gatewayCode);
    }

    /** 해지하고, 해지 요청의 응답이 싣는 상태를 돌려준다. */
    public ProStatus.View cancel(UUID userId) {
        payments.cancel(userId);
        return status.view(userId);
    }

    public ProStatus.View view(UUID userId) {
        return status.view(userId);
    }

    public boolean pro(UUID userId) {
        return status.pro(userId);
    }
}
