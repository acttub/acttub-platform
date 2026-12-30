package com.acttub.actingapi.billing.billing;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import com.acttub.actingapi.billing.billing.BillingDtos.BillingCheckout;
import com.acttub.actingapi.billing.billing.BillingDtos.BillingMe;
import com.acttub.actingapi.platform.security.AccountSecrets;
import org.mockito.stubbing.Answer;

/** 결제의 세 서비스를 운영과 같게 엮은 한 벌. 테스트가 콜백, 해지, 조회를 한 손잡이로 부른다. */
public final class WebBilling {
    public final ProStatus status;
    public final SubscriptionService payments;
    public final CheckoutService checkouts;

    public WebBilling(BillingSettings settings, BillingRepository repository, AppBillingGateway gateway, AccountSecrets secrets,
            Clock clock, BillingMailer mailer, RefundNotifier refunds) {
        status = new ProStatus(settings, repository, clock);
        payments = new SubscriptionService(settings, repository, gateway, secrets, clock, mailer, refunds);
        checkouts = new CheckoutService(settings, repository, gateway, secrets, clock, payments);
    }

    public BillingCheckout startCheckout(UUID userId, boolean guest, String purpose, String plan) {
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
    public BillingMe cancel(UUID userId) {
        payments.cancel(userId);
        return status.view(userId);
    }

    public BillingMe view(UUID userId) {
        return status.view(userId);
    }

    public boolean pro(UUID userId) {
        return status.pro(userId);
    }

    /** 실제 장부를 부르기 바로 전에만 다른 요청을 끼워 넣는다. 예외도 원래 호출대로 전한다. */
    static BillingRepository intercept(BillingRepository real, Consumer<String> before) {
        Answer<Object> delegate = delegatesTo(real);
        return mock(BillingRepository.class, call -> {
            before.accept(call.getMethod().getName());
            return delegate.answer(call);
        });
    }

    static AccountSecrets fakeSecrets(UnaryOperator<String> encrypt, UnaryOperator<String> decrypt) {
        AccountSecrets secrets = mock(AccountSecrets.class);
        when(secrets.encrypt(any())).thenAnswer(call -> encrypt.apply(call.getArgument(0)));
        when(secrets.decrypt(any())).thenAnswer(call -> decrypt.apply(call.getArgument(0)));
        return secrets;
    }
}
