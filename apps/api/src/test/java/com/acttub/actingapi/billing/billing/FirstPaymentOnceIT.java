package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.acttub.actingapi.billing.billing.app.SubscriptionService.Result;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 한 사람의 첫 결제는 구독 창이 몇 개 겹쳐도 한 번만 승인된다(SOMA-1281, TLA+ 성질 NoDoubleCharge). */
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
}
