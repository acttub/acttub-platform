package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BillingMailerConfigurationTest {
    private final BillingConfiguration configuration = new BillingConfiguration();

    @Test
    @DisplayName("구독 메일은 Resend 키가 있을 때만 실제로 보낸다")
    void sendsOnlyWithAKey() {
        assertThat(configuration.billingMailer("", "ACTTUB <no-reply@acttub.com>")).isSameAs(BillingMailer.NONE);
        assertThat(configuration.billingMailer(" ", "ACTTUB <no-reply@acttub.com>")).isSameAs(BillingMailer.NONE);
        assertThat(configuration.billingMailer("re_key", "ACTTUB <no-reply@acttub.com>"))
                .isInstanceOf(ResendBillingMailer.class);
    }
}
