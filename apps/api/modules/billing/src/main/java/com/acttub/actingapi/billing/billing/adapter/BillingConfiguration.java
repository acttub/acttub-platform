package com.acttub.actingapi.billing.billing.adapter;

import java.time.Clock;

import com.acttub.actingapi.billing.billing.adapter.mail.ResendBillingMailer;
import com.acttub.actingapi.billing.billing.adapter.toss.TossBillingGateway;
import com.acttub.actingapi.billing.billing.app.AppBillingGateway;
import com.acttub.actingapi.billing.billing.app.BillingKeyCipher;
import com.acttub.actingapi.billing.billing.app.BillingMailer;
import com.acttub.actingapi.billing.billing.app.BillingRepository;
import com.acttub.actingapi.billing.billing.app.BillingSettings;
import com.acttub.actingapi.billing.billing.app.CheckoutService;
import com.acttub.actingapi.billing.billing.app.PgReviewGateway;
import com.acttub.actingapi.billing.billing.app.ProStatus;
import com.acttub.actingapi.billing.billing.app.RefundNotifier;
import com.acttub.actingapi.billing.billing.app.RenewalWorker;
import com.acttub.actingapi.billing.billing.app.SubscriptionService;
import com.acttub.actingapi.platform.security.AccountSecrets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * ACTTUB Pro 결제(SOMA-818) 조립. 빈은 늘 서지만 웹 토스 결제는 {@code BILLING_WEB_ENABLED=true} 이고 설정(토스 키·공개 주소·
 * 웹 복귀 주소)이 맞을 때만 열린다 — 닫혀 있으면 결제 시작이 404 {@code billing_unavailable} 이라 실결제가 나가지 않는다.
 * 앱의 Pro 화면은 {@code BILLING_APP_ENABLED}(스토어 결제 2단계가 붙을 자리) 뒤에 있다. 무료 한도({@code BILLING_FREE_LIMITS_ENABLED})도 기본 꺼짐이다. 닫힌 이유는 비밀 값 없이 한 줄 남긴다.
 *
 * <p>PG 심사 전용 결제({@code PgReviewConfiguration})와 같은 토스 게이트웨이 구현을 쓰지만 빈은 따로 만든다 — 둘의 키와
 * 켜는 스위치가 다르다.
 */
@Configuration(proxyBeanMethods = false)
class BillingConfiguration {
    private static final Logger LOG = LoggerFactory.getLogger(BillingConfiguration.class);

    @Bean
    BillingSettings billingSettings(
            @Value("${BILLING_WEB_ENABLED:false}") boolean enabled,
            @Value("${BILLING_APP_ENABLED:false}") boolean appEnabled,
            @Value("${BILLING_FREE_LIMITS_ENABLED:false}") boolean freeLimits,
            @Value("${BILLING_PUBLIC_ORIGIN:}") String origin,
            @Value("${BILLING_WEB_RETURN_URL:}") String returnUrl,
            @Value("${BILLING_TOSS_CLIENT_KEY:}") String clientKey,
            @Value("${BILLING_TOSS_SECRET_KEY:}") String secretKey,
            @Value("${BILLING_WEB_YEARLY_ENABLED:false}") boolean webYearly) {
        BillingSettings settings = new BillingSettings(enabled, appEnabled, freeLimits, origin, returnUrl, clientKey, secretKey,
                webYearly);
        if (enabled) {
            String reason = settings.invalidReason();
            if (reason == null) {
                LOG.info("web billing enabled origin={} freeLimits={} yearly={}", settings.origin(), settings.limitsEnforced(),
                        settings.webYearlyUsable());
            } else {
                LOG.error("web billing enabled but closed reason={}", reason);
            }
        }
        return settings;
    }

    @Bean
    BillingKeyCipher billingKeyCipher(AccountSecrets secrets) {
        return new AccountSecretsBillingKeyCipher(secrets);
    }

    /** 토스 실물. 운영은 라이브 키, dev 는 테스트 키다(키 종류는 BillingSettings 가 맞춰 본다). 테스트는 이 빈을 가짜로 바꾼다. */
    @Bean
    @ConditionalOnMissingBean(AppBillingGateway.class)
    AppBillingGateway appBillingGateway(BillingSettings settings) {
        TossBillingGateway toss = TossBillingGateway.allowingLive(settings::secretKey);
        return new AppBillingGateway() {
            @Override
            public PgReviewGateway.IssuedKey issue(String authKey, String customerKey) {
                return toss.issue(authKey, customerKey);
            }

            @Override
            public PgReviewGateway.Approval approve(String billingKey, String customerKey, String orderId, long amount,
                    String orderName, String customerEmail, String idempotencyKey) {
                return toss.approve(billingKey, customerKey, orderId, amount, orderName, customerEmail, idempotencyKey);
            }

            @Override
            public PgReviewGateway.Approval lookup(String orderId) {
                return toss.lookup(orderId);
            }
        };
    }

    /**
     * 구독 메일(SOMA-961). {@code BILLING_MAIL_ENABLED=true} 이고 Resend 키가 있을 때만 보낸다. 그 밖에는 아무것도 보내지 않는다.
     */
    @Bean
    @ConditionalOnMissingBean(BillingMailer.class)
    BillingMailer billingMailer(@Value("${BILLING_MAIL_ENABLED:false}") boolean enabled,
            @Value("${RESEND_API_KEY:}") String apiKey,
            @Value("${BILLING_MAIL_FROM:ACTTUB <no-reply@acttub.com>}") String from) {
        if (!enabled) {
            return BillingMailer.NONE;
        }
        if (apiKey == null || apiKey.isBlank()) {
            LOG.error("billing mail enabled but closed reason=resend_key_missing");
            return BillingMailer.NONE;
        }
        LOG.info("billing mail enabled from={}", from);
        return new ResendBillingMailer(apiKey.strip(), from.strip());
    }

    @Bean
    ProStatus proStatus(BillingSettings settings, BillingRepository repository, Clock clock) {
        return new ProStatus(settings, repository, clock);
    }

    @Bean
    SubscriptionService subscriptionService(BillingSettings settings, BillingRepository repository,
            AppBillingGateway gateway, BillingKeyCipher cipher, Clock clock, BillingMailer mailer, RefundNotifier refunds) {
        return new SubscriptionService(settings, repository, gateway, cipher, clock, mailer, refunds);
    }

    @Bean
    CheckoutService checkoutService(BillingSettings settings, BillingRepository repository, AppBillingGateway gateway,
            BillingKeyCipher cipher, Clock clock, SubscriptionService payments) {
        return new CheckoutService(settings, repository, gateway, cipher, clock, payments);
    }

    @Bean
    RenewalWorker renewalWorker(SubscriptionService service, BillingRepository repository, Clock clock) {
        return new RenewalWorker(service, repository, clock);
    }
}
