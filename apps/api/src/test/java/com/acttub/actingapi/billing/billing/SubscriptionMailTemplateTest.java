package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.acttub.actingapi.billing.billing.BillingMailer.FailedMail;
import com.acttub.actingapi.billing.billing.BillingMailer.PaidMail;
import com.acttub.actingapi.billing.billing.BillingRules.Plan;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SubscriptionMailTemplateTest {
    private static PaidMail mail(boolean first, String name) {
        return new PaidMail("actor@example.com", name, first, "pro-first-97ea0560", 3900, "하나", "53183800****5678",
                Instant.parse("2026-11-01T06:52:12Z"), Instant.parse("2026-11-01T06:52:12Z"),
                Instant.parse("2026-12-01T06:52:12Z"), Plan.MONTHLY);
    }

    @Test
    @DisplayName("연 구독 메일은 연 상품명·금액·1년 이용 기간과 매년 자동결제 문구를 싣는다")
    void yearlyMailNamesTheYearlyPlan() {
        PaidMail yearly = new PaidMail("actor@example.com", "QAtest", true, "pro-first-97ea0560", 32500, "하나",
                "53183800****5678", Instant.parse("2026-11-01T06:52:12Z"), Instant.parse("2026-11-01T06:52:12Z"),
                Instant.parse("2027-11-01T06:52:12Z"), Plan.YEARLY);
        SubscriptionMailTemplate.Rendered r = SubscriptionMailTemplate.render(yearly);
        assertThat(r.subject()).isEqualTo("Pro 구독을 시작했어요 · 32,500원 결제 완료");
        assertThat(r.html()).contains("ACTTUB Pro 연 구독", "32,500원 (부가세 포함)", "2026.11.01 ~ 2027.10.31",
                "2027.11.01 · 32,500원", "해지하지 않으면 매년 결제일에").doesNotContain("월 구독", "매달");
        assertThat(r.text()).contains("상품: ACTTUB Pro 연 구독", "해지하지 않으면 매년 결제일에");
    }

    @Test
    @DisplayName("월 구독 메일의 상품명과 자동결제 문구는 그대로다")
    void monthlyMailKeepsTheMonthlyCopy() {
        SubscriptionMailTemplate.Rendered r = SubscriptionMailTemplate.render(mail(true, "QAtest"));
        assertThat(r.html()).contains("ACTTUB Pro 월 구독", "해지하지 않으면 매달 결제일에").doesNotContain("연 구독", "매년");
    }

    @Test
    @DisplayName("첫 결제 메일은 고른 시안의 제목·인사·결제 정보·해지·환불·사업자 정보를 모두 담는다")
    void firstPaymentMailCarriesTheContract() {
        SubscriptionMailTemplate.Rendered r = SubscriptionMailTemplate.render(mail(true, "QAtest"));
        assertThat(r.subject()).isEqualTo("Pro 구독을 시작했어요 · 3,900원 결제 완료");
        assertThat(r.html()).contains("QAtest님, Pro를 시작했어요", "오늘부터 아래 기능을 제한 없이 쓸 수 있어요.",
                "ACTTUB Pro 월 구독", "3,900원 (부가세 포함)", "하나카드 ····5678", "2026.11.01 15:52",
                "2026.11.01 ~ 2026.11.30", "2026.12.01 · 3,900원", "pro-first-97ea0560",
                "https://acttub.com/account", "https://acttub.com/refund", "796-11-03104", "2026-서울동대문-1884",
                "다음 결제일은 12월 1일이에요.");
        assertThat(r.text()).contains("다음 결제일: 2026.12.01 · 3,900원", "해지·환불 정책: https://acttub.com/refund");
    }

    @Test
    @DisplayName("자동결제 메일은 갱신 제목을 쓰고, 이름이 없으면 이름 없이 인사한다")
    void renewalAndMissingName() {
        SubscriptionMailTemplate.Rendered r = SubscriptionMailTemplate.render(mail(false, null));
        assertThat(r.subject()).isEqualTo("Pro 구독이 갱신됐어요 · 3,900원 결제 완료");
        assertThat(r.html()).contains(">Pro 구독이 갱신됐어요</h1>", "이번 기간에도").doesNotContain("null");
    }

    @Test
    @DisplayName("결제 실패 메일은 금액·카드·다음 결제일과 카드 바꾸기, 재시도와 해지가 어떻게 되는지를 싣는다")
    void failedMailTellsHowToFixTheCard() {
        FailedMail mail = new FailedMail("actor@example.com", "<b>QA</b>", "pro-1", 32500, "하나", "53183800****5678",
                Instant.parse("2027-01-10T16:00:00Z"), Plan.YEARLY);
        SubscriptionMailTemplate.Rendered r = SubscriptionMailTemplate.render(mail);
        assertThat(r.subject()).isEqualTo("Pro 결제가 안 됐어요 · 카드를 확인해 주세요");
        assertThat(r.html()).contains("&lt;b&gt;QA&lt;/b&gt;님, Pro 결제가 안 됐어요", "ACTTUB Pro 연 구독", "32,500원 (부가세 포함)",
                "하나카드 ····5678", "2027.01.11", "1월 11일에 다시 결제를 시도해요.", ">카드 바꾸기</a>", "https://acttub.com/account",
                "하루에 한 번씩 3번까지", "그동안 쓴 날의 요금은 받지 않아요", "구독이 바로 끝나고").doesNotContain("결제 완료", "<b>QA</b>", "null");
        assertThat(r.text()).contains("다음 결제 시도: 2027.01.11", "카드 바꾸기: https://acttub.com/account", "하루에 한 번씩 3번까지");
        assertThat(mail.toString()).doesNotContain("actor@example.com", "5678", "QA");
        FailedMail unnamed = new FailedMail("actor@example.com", " ", "pro-1", 3900, null, null, mail.nextRetryAt(), Plan.MONTHLY);
        assertThat(SubscriptionMailTemplate.render(unnamed).html()).contains(">Pro 결제가 안 됐어요</h1>");
    }

    @Test
    @DisplayName("닉네임은 HTML 로 해석되지 않게 이스케이프한다")
    void escapesUserText() {
        String name = "한글·é©😀<b>x</b>&\"'&amp;";
        SubscriptionMailTemplate.Rendered r = SubscriptionMailTemplate.render(mail(true, name));
        assertThat(r.html()).contains("한글·é©😀&lt;b&gt;x&lt;/b&gt;&amp;&quot;&#39;&amp;amp;님").doesNotContain("<b>x</b>");
        assertThat(r.text()).contains(name + "님");
        assertThat(SubscriptionMailTemplate.esc(null)).isEmpty();
        assertThat(SubscriptionMailTemplate.esc("")).isEmpty();
    }

    @Test
    void cardLabel() {
        assertThat(SubscriptionMailTemplate.card("신한카드", "43301234****123*")).isEqualTo("신한카드 ····123*");
        assertThat(SubscriptionMailTemplate.card(null, null)).isEqualTo("카드");
    }
}
