package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.acttub.actingapi.billing.billing.app.BillingRepository;
import com.acttub.actingapi.billing.billing.app.CheckoutService.Result;
import com.acttub.actingapi.billing.billing.domain.BillingRules;
import com.acttub.actingapi.billing.billing.domain.StoreState;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 한 사람의 첫 결제는 구독 창이 몇 개 겹쳐도 한 번만 승인되고(SOMA-1281, TLA+ 성질 NoDoubleCharge), 승인된 첫 결제는 탈퇴·서버
 * 멈춤과 겹쳐도 구독이 되거나 결제하지 않는다(PaidIsServedOrRefunded).
 */
class FirstPaymentOnceIT extends WebBillingInterleaving {

    @Test
    @DisplayName("한 창의 승인을 기다리는 사이 다른 창의 콜백이 끝까지 돌아도 첫 결제는 한 번이고, 늦은 창은 결과 모름으로 돌아간다")
    void twoCheckoutsChargeTheFirstPeriodOnce() {
        String c1 = open("subscribe");
        String c2 = open("subscribe");
        List<Result> second = new ArrayList<>();
        toss.during = order -> second.add(complete(c2));

        assertThat(complete(c1)).isEqualTo(Result.DONE);

        assertThat(second).containsExactly(Result.UNKNOWN);
        assertThat(toss.charged()).hasSize(1);
        assertThat(payments("first", "done")).isEqualTo(1);
        assertThat(subscription()).startsWith("active ");
        assertThat(refunds).isEmpty();
    }

    @Test
    @DisplayName("첫 창의 콜백이 어느 저장소 호출 앞에서 멈췄다 가든, 그 사이 다른 창의 콜백이 끝까지 돌아도 첫 결제는 한 번이다")
    void secondCheckoutAnywhereInTheFirstChargesOnce() {
        SoftAssertions soft = new SoftAssertions();
        for (int k = 1; k < 100; k++) {
            reset();
            String c1 = open("subscribe");
            String c2 = open("subscribe");
            preemptAt = calls + k;
            preempt = () -> complete(c2);

            complete(c1);

            if (preempt != null) {
                break;
            }
            soft.assertThat(toss.charged()).as("첫 창의 %d번째 저장소 호출 앞", k).hasSize(1);
            soft.assertThat(payments("first", "done")).as("첫 창의 %d번째 저장소 호출 앞", k).isEqualTo(1);
            soft.assertThat(subscription()).as("첫 창의 %d번째 저장소 호출 앞", k).startsWith("active ");
            soft.assertThat(refunds).as("첫 창의 %d번째 저장소 호출 앞", k).isEmpty();
        }
        soft.assertAll();
    }

    @Test
    @DisplayName("결과 모르는 첫 결제를 다시 묻는 동안 어느 저장소 호출 앞에서든 다른 창의 콜백이 끝까지 돌아도 첫 결제는 한 번이다")
    void secondCheckoutAnywhereInTheRecheckChargesOnce() {
        SoftAssertions soft = new SoftAssertions();
        for (int k = 1; k < 100; k++) {
            reset();
            String c1 = open("subscribe");
            String c2 = open("subscribe");
            toss.lose = true;
            assertThat(complete(c1)).isEqualTo(Result.UNKNOWN);
            toss.lose = false;
            clock.advance(Duration.ofMinutes(11));
            preemptAt = calls + k;
            preempt = () -> complete(c2);

            assertThat(worker.runOnce()).isTrue();

            if (preempt != null) {
                break;
            }
            soft.assertThat(toss.charged()).as("재확인의 %d번째 저장소 호출 앞", k).hasSize(1);
            soft.assertThat(payments("first", "done")).as("재확인의 %d번째 저장소 호출 앞", k).isEqualTo(1);
            soft.assertThat(subscription()).as("재확인의 %d번째 저장소 호출 앞", k).startsWith("active ");
            soft.assertThat(refunds).as("재확인의 %d번째 저장소 호출 앞", k).isEmpty();
        }
        soft.assertAll();
    }

    @Test
    @DisplayName("카드 등록 창을 연 뒤 스토어 구독이 시작됐으면 카드를 저장하지도 결제하지도 않고, 스토어 구독 줄을 그대로 둔다")
    void storeSubscriptionStartedAfterOpeningTheCheckoutIsKept() {
        String c1 = open("subscribe");
        Instant end = clock.instant().plus(Duration.ofDays(30));
        before.put("saveCard", () -> assertThat(realRepository.saveStore(user, new StoreState(BillingRules.PROVIDER_APPLE,
                "acttub_pro_monthly", "txn-1", BillingRules.Status.ACTIVE, clock.instant(), end, null), clock.instant()))
                .isEqualTo(BillingRepository.StoreSave.SAVED));

        assertThat(complete(c1)).isEqualTo(Result.FAILED);

        assertThat(toss.calls).isEmpty();
        assertThat(jdbc.queryForMap("SELECT provider, status, billing_key, store_transaction_id FROM billing_subscriptions"))
                .containsEntry("provider", "apple").containsEntry("status", "active").containsEntry("billing_key", null)
                .containsEntry("store_transaction_id", "txn-1");
        assertThat(service.view(user).pro()).isTrue();
    }

    @Test
    @DisplayName("카드를 저장한 뒤 첫 결제를 열기 전에 탈퇴가 끝나면 결제 기록 없이 결제하지 않고 failed 로 돌아간다")
    void withdrawalBeforeOpeningTheFirstPaymentChargesNothing() {
        String c1 = open("subscribe");
        before.put("openFirstPayment", () -> profiles.withdraw(user));

        assertThat(complete(c1)).isEqualTo(Result.FAILED);

        assertThat(toss.calls).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM billing_payments", Integer.class)).isZero();
        assertThat(subscription()).startsWith("expired ");
        assertThat(refunds).isEmpty();
    }

    @Test
    @DisplayName("첫 결제가 승인된 뒤 done 을 적기 전에 서버가 멈추면 결과 모름으로 남고, 재확인이 같은 주문으로 다시 물어 구독을 연다")
    void serverStopAfterTheFirstApprovalIsRecoveredByTheRecheck() {
        String c1 = open("subscribe");
        before.put("finishFirstPayment", () -> {
            throw new Error("server stopped");
        });
        assertThatThrownBy(() -> complete(c1)).hasMessage("server stopped");

        // 결제 기록의 updated_at 은 DB 시각이라 재확인의 10분 침묵도 지금 시각에서 센다.
        clock.set(Instant.now().plus(Duration.ofMinutes(11)));
        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.charged()).hasSize(1);
        assertThat(payments("first", "done")).isEqualTo(1);
        assertThat(subscription()).startsWith("active ");
        assertThat(refunds).isEmpty();
    }
}
