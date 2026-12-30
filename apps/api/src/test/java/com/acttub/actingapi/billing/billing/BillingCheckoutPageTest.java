package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.acttub.actingapi.billing.billing.BillingRules.Plan;
import com.acttub.actingapi.billing.billing.BillingRules.Purpose;
import com.acttub.actingapi.billing.billing.CheckoutService.CheckoutPage;
import com.acttub.actingapi.billing.billing.CheckoutService.Result;
import com.acttub.actingapi.platform.security.ClientAddress;
import com.acttub.actingapi.platform.security.FixedWindowRateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class BillingCheckoutPageTest {
    @Test
    void pageOpensTossBillingAuthWithValuesAsJsonOnly() {
        String html = html(Plan.MONTHLY);
        assertThat(html).contains(BillingCheckoutPageController.TOSS_SDK_URL)
                .contains("requestBillingAuth")
                .contains("월 3,900원")
                .contains("https://acttub.com/pricing/result?status=canceled")
                .contains("\"customerKey\":\"acttub_\\u003c/script>\\u003cb>\"")
                .doesNotContain("</script><b>");
    }

    @Test
    void expiredAndRateLimitedPagesKeepTheirMessages() {
        var limiter = mock(FixedWindowRateLimiter.class);
        var controller = new BillingCheckoutPageController(mock(CheckoutService.class), limiter, new ClientAddress(""));
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("192.0.2.1");
        when(limiter.allow("billing-web:192.0.2.1", 60)).thenReturn(true, false);

        var expired = controller.page("expired", request);
        assertThat(expired.getStatusCode().value()).isEqualTo(404);
        assertThat(expired.getBody()).contains("<p class=\"msg\">결제 창이 만료됐어요. 앱에서 다시 시작해 주세요.</p>");
        var limited = controller.page("expired", request);
        assertThat(limited.getStatusCode().value()).isEqualTo(429);
        assertThat(limited.getBody()).contains("<p class=\"msg\">잠시 뒤 다시 시도해 주세요.</p>");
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
