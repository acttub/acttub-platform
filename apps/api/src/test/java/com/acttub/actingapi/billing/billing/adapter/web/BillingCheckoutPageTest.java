package com.acttub.actingapi.billing.billing.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.acttub.actingapi.billing.billing.domain.BillingRules.Plan;
import com.acttub.actingapi.billing.billing.domain.BillingRules.Purpose;
import com.acttub.actingapi.billing.billing.app.CheckoutService.CheckoutPage;
import com.acttub.actingapi.billing.billing.app.CheckoutService.Result;
import org.junit.jupiter.api.Test;

class BillingCheckoutPageTest {
    @Test
    void pageOpensTossBillingAuthWithValuesAsJsonOnly() {
        String html = html(Plan.MONTHLY);
        assertThat(html).contains(BillingCheckoutPageController.TOSS_SDK_URL)
                .contains("requestBillingAuth")
                .contains("월 3,900원")
                .contains("https://acttub.com/pricing/result?status=canceled")
                .doesNotContain("</script><b>");
    }

    @Test
    void pageShowsThePriceOfTheChosenPlan() {
        assertThat(html(Plan.YEARLY)).contains("연 32,500원").doesNotContain("월 3,900원");
    }

    @Test
    void returnUrlCarriesOnlyTheResult() {
        assertThat(BillingCheckoutPageController.returnUrl("https://acttub.com/pricing/result", Result.DONE))
                .isEqualTo("https://acttub.com/pricing/result?status=done");
    }

    private static String html(Plan plan) {
        return BillingCheckoutPageController.checkoutHtml(new CheckoutPage("test_ck_x", "acttub_</script><b>",
                Purpose.SUBSCRIBE, plan, "https://dev.acttub.com/v2/billing/web/checkout/s/success",
                "https://dev.acttub.com/v2/billing/web/checkout/s/fail", "https://acttub.com/pricing/result"));
    }
}
