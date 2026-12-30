package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.acttub.actingapi.billing.billing.app.SubscriptionService.Result;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 결과 모르는 결제를 다시 물을 때 빌링키가 지워졌으면 토스에 주문 ID 로 조회한다(SOMA-1282, billing-model-check 의
 * LedgerMatchesToss).
 */
class BillingRecheckWithoutKeySoma1282IT extends WebBillingInterleaving {

    /** 장부의 done·failed 가 토스의 결과와 같다(LedgerMatchesToss). */
    @AfterEach
    void ledgerMatchesToss() {
        for (Map<String, Object> row : jdbc.queryForList("SELECT order_id, status FROM billing_payments")) {
            String order = (String) row.get("order_id");
            if ("done".equals(row.get("status"))) {
                assertThat(toss.decided.get(order)).as(order).isEqualTo("charged");
            }
            if ("failed".equals(row.get("status"))) {
                assertThat(toss.decided.get(order)).as(order).isNotEqualTo("charged");
            }
        }
    }

    @Test
    @DisplayName("자동결제 응답을 잃은 사이 탈퇴하면, 재확인은 승인하지 않고 주문 ID 로 조회해 토스의 결과(done)를 적는다")
    void renewalWithdrawnWhileApprovalLostIsLookedUp() {
        String order = renewalLostWhileWithdrawing();

        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isTrue();

        assertThat(ledger(order)).isEqualTo("done");
        assertThat(toss.calls).filteredOn(order::equals).hasSize(1);
        assertThat(toss.lookups).containsExactly(order);
    }

    @Test
    @DisplayName("거절된 첫 결제가 키를 지우기 직전에 다른 창이 새 카드로 결제하고 응답을 잃으면, 키가 지워진 그 첫 결제를 조회해 done 으로 적고 구독을 연다")
    void firstPaymentWhoseKeyAnotherCheckoutDroppedIsLookedUp() {
        String c1 = open("subscribe");
        String c2 = open("subscribe");
        toss.decide = order -> toss.decided.isEmpty() ? "declined" : "charged";
        before.put("dropUnpaidKey", () -> {
            toss.lose = true;
            assertThat(complete(c2)).isEqualTo(Result.UNKNOWN);
            toss.lose = false;
        });
        assertThat(complete(c1)).isEqualTo(Result.FAILED);
        String declined = toss.calls.getFirst();
        String lost = toss.calls.getLast();
        assertThat(ledger(declined)).isEqualTo("failed");
        assertThat(ledger(lost)).isEqualTo("unknown");
        assertThat(billingKey()).isNull();

        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isTrue();

        assertThat(ledger(lost)).isEqualTo("done");
        assertThat(toss.calls).filteredOn(lost::equals).hasSize(1);
        assertThat(toss.lookups).containsExactly(lost);
        assertThat(subscription()).startsWith("active ");
    }

    @Test
    @DisplayName("조회에서 토스가 주문을 모른다(404)고 하면 실패로 단정하지 않고 결과 모름으로 남기며 다시 승인하지 않는다")
    void notFoundOnLookupStaysUnknown() {
        String order = renewalLostWhileWithdrawing();
        toss.lookupNotFound = true;

        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isTrue();

        assertThat(jdbc.queryForObject(
                "SELECT status || ' ' || failure_code || ' ' || check_count FROM billing_payments WHERE order_id=?",
                String.class, order)).isEqualTo("unknown NOT_FOUND_PAYMENT 1");
        assertThat(toss.calls).filteredOn(order::equals).hasSize(1);
        assertThat(toss.lookups).containsExactly(order);
        assertThat(worker.runOnce()).isFalse();
    }

    /** 구독하고 한 기간 뒤 자동결제 승인 중에 탈퇴한다. 토스는 결제했고 응답은 잃었다. 그 주문 ID 를 돌려준다. */
    private String renewalLostWhileWithdrawing() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.during = order -> profiles.withdraw(user);
        toss.lose = true;
        assertThat(worker.runOnce()).isTrue();
        toss.lose = false;
        String order = toss.calls.getLast();
        assertThat(ledger(order)).isEqualTo("unknown");
        assertThat(billingKey()).isNull();
        return order;
    }

    private String ledger(String order) {
        return jdbc.queryForObject("SELECT status FROM billing_payments WHERE order_id=?", String.class, order);
    }

    private String billingKey() {
        return jdbc.queryForObject("SELECT billing_key FROM billing_subscriptions WHERE user_id=?", String.class, user);
    }
}
