package com.acttub.actingapi.billing.billing;

import java.time.Instant;

/**
 * 웹 Pro 구독 메일(SOMA-961) Port. 보내기는 결제를 막지 않는다(구현은 실패를 삼킨다).
 */
public interface BillingMailer {
    /** 메일을 끈 상태. 아무것도 보내지 않는다. */
    BillingMailer NONE = mail -> { };

    /**
     * 결제가 끝났다. 전자상거래법 제13조 제2항의 계약내용 전자문서로 쓴다 — 상품·금액·결제 시기·다음 결제일·해지·환불·약관·사업자
     * 정보를 한 통에 담는다.
     */
    void paymentDone(PaidMail mail);

    /** 자동결제가 처음 거절돼 재시도를 시작했다. 카드를 고칠 시간을 준다. */
    default void paymentFailed(FailedMail mail) {
    }

    /**
     * @param first        첫 결제면 true, 매달 자동결제면 false
     * @param periodStart  이번 결제로 열린 이용 기간의 시작
     * @param periodEnd    이용 기간의 끝(= 다음 결제일)
     * @param plan         요금제(월·연). 상품명과 자동결제 주기 문구가 이것을 따른다
     */
    record PaidMail(String to, String name, boolean first, String orderId, long amount, String cardCompany,
            String cardNumber, Instant paidAt, Instant periodStart, Instant periodEnd, BillingRules.Plan plan) {
        @Override
        public String toString() {
            return "PaidMail[to=redacted, first=" + first + ", orderId=" + orderId + ", amount=" + amount + "]";
        }
    }

    /**
     * @param orderId     결제하지 못한 기간의 첫 자동결제 주문 번호. 같은 기간의 메일이 한 번만 나가게 한다
     * @param nextRetryAt 다음에 다시 결제하는 때
     */
    record FailedMail(String to, String name, String orderId, long amount, String cardCompany, String cardNumber,
            Instant nextRetryAt, BillingRules.Plan plan) {
        @Override
        public String toString() {
            return "FailedMail[to=redacted, orderId=" + orderId + ", amount=" + amount + "]";
        }
    }
}
