package com.acttub.actingapi.billing.billing;

/**
 * 앱 Pro 정기결제(SOMA-818)가 쓰는 토스 자동결제 Port. 구현은 {@link TossBillingGateway} 에 있다.
 *
 * <p>구현은 authKey·billingKey·시크릿 키를 반환값·예외 메시지·로그 어디에도 싣지 않는다.
 */
public interface AppBillingGateway {
    /** authKey 를 빌링키로 바꾼다. 토스가 준 카드 표시값(카드사·가린 번호)을 함께 돌려준다. */
    IssuedKey issue(String authKey, String customerKey);

    /**
     * 빌링키로 즉시 한 번 승인한다. 같은 {@code idempotencyKey} 는 같은 결제로 취급된다. {@code customerEmail} 은 비어도 된다.
     * 있으면 토스가 결제내역 메일을 보낸다.
     */
    Approval approve(String billingKey, String customerKey, String orderId, long amount, String orderName,
            String customerEmail, String idempotencyKey);

    /** 토스에 그 주문 ID 의 결제가 없다는 {@link #lookup} 의 코드. 승인 요청이 토스에 닿지 않은 주문이다. */
    String ORDER_NOT_FOUND = "NOT_FOUND_PAYMENT";

    /**
     * 주문 ID 로 토스의 결제를 조회만 한다. 승인하지 않는다. 돌려준 {@code status} 는 토스 결제 상태(DONE·ABORTED 등)다. 조회하지 못하면
     * 결과 모름 {@link GatewayException} 이고, 그런 주문이 없다는 답이면 그 코드가 {@link #ORDER_NOT_FOUND} 다.
     */
    Approval lookup(String orderId);

    /** {@code billingKey} 는 비밀 값이다. {@link #toString()} 이 싣지 않는다. */
    record IssuedKey(String billingKey, String cardCompany, String cardNumber) {
        @Override
        public String toString() {
            return "IssuedKey[billingKey=redacted, cardCompany=" + cardCompany + ", cardNumber=" + cardNumber + "]";
        }
    }

    record Approval(String status, String orderId, long amount, String approvedAt) {
    }

    /** 토스가 거절했거나({@link Outcome#REJECTED}) 결과를 모른다({@link Outcome#UNKNOWN}, 시간 초과 등). */
    final class GatewayException extends RuntimeException {
        public enum Outcome {
            REJECTED,
            UNKNOWN
        }

        private final Outcome outcome;
        private final String code;

        public GatewayException(Outcome outcome, String code) {
            super("toss billing gateway " + outcome + " " + code);
            this.outcome = outcome;
            this.code = code;
        }

        public Outcome outcome() {
            return outcome;
        }

        /** 토스의 오류 코드(대문자·숫자·밑줄) 또는 우리 코드. 비밀 값이 아니다. */
        public String code() {
            return code;
        }
    }
}
