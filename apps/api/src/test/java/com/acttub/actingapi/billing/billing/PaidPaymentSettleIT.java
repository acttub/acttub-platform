package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.acttub.actingapi.account.profile.app.ProfileService;
import com.acttub.actingapi.billing.billing.app.AppBillingGateway;
import com.acttub.actingapi.billing.billing.app.BillingKeyCipher;
import com.acttub.actingapi.billing.billing.app.BillingRepository;
import com.acttub.actingapi.billing.billing.app.BillingSettings;
import com.acttub.actingapi.billing.billing.app.PgReviewGateway;
import com.acttub.actingapi.billing.billing.app.PgReviewGateway.GatewayException;
import com.acttub.actingapi.billing.billing.app.RefundNotifier;
import com.acttub.actingapi.billing.billing.app.RenewalWorker;
import com.acttub.actingapi.billing.billing.app.SubscriptionService;
import com.acttub.actingapi.support.MutableClock;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 토스에서 승인된 결제는 구독 기간이 되거나 환불 알림이 나간다(SOMA-1284, billing-model-check 의 PaidIsServedOrRefunded). 형식 검증이
 * 찾은 경로를 실제 서비스·실제 PostgreSQL 로 걷는다.
 *
 * <p>겹치는 요청은 스레드 대신, 한 요청이 저장소 메서드나 토스 승인에 들어가기 직전에 다른 요청을 끝까지 돌려 만든다. 서비스 메서드에는
 * 트랜잭션이 없고 저장소 메서드마다 따로 커밋하므로 두 스레드가 그 순서로 도는 것과 같다. {@link #before} 는 저장소 메서드 이름에 한 번
 * 거는 고리이고({@link Error} 를 던지면 그 자리에서 서버가 멈춘 것이다), {@link Toss#during} 은 승인 요청 한 번에 거는 고리다.
 */
@SpringBootTest(properties = {
        "JWT_SECRET=test-secret",
        "BILLING_WEB_ENABLED=true",
        "BILLING_WEB_RETURN_URL=https://acttub.com/pricing/result",
        "BILLING_PUBLIC_ORIGIN=https://billing.acttub.test",
        "BILLING_TOSS_CLIENT_KEY=test_ck_fakefakefake1234",
        "BILLING_TOSS_SECRET_KEY=test_sk_fakefakefake1234",
        "BILLING_RENEWAL_POLL_MS=3600000",
        "BILLING_RENEWAL_INITIAL_DELAY_MS=3600000"})
@Import(MutableClock.Fixture.class)
class PaidPaymentSettleIT {
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    BillingRepository realRepository;
    @Autowired
    BillingSettings settings;
    @Autowired
    BillingKeyCipher cipher;
    @Autowired
    MutableClock clock;
    @Autowired
    ProfileService profiles;

    final Map<String, Runnable> before = new HashMap<>();
    final Toss toss = new Toss();
    final List<RefundNotifier.Refund> refunds = new ArrayList<>();
    SubscriptionService service;
    RenewalWorker worker;
    UUID user;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        clock.set(Instant.parse("2026-11-02T01:00:00Z"));
        user = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status,email) VALUES (?,'active',?)", user, user + "@example.test");
        BillingRepository repository = (BillingRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {BillingRepository.class}, (proxy, method, args) -> {
                    Runnable hook = before.remove(method.getName());
                    if (hook != null) {
                        hook.run();
                    }
                    try {
                        return method.invoke(realRepository, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        service = new SubscriptionService(settings, repository, toss, cipher, clock, mail -> { }, refunds::add);
        worker = new RenewalWorker(service, repository, clock);
    }

    // ---- 자동결제와 탈퇴·해지 ----

    @Test
    @DisplayName("스케줄러가 구독을 읽은 뒤 탈퇴하면 빌링키가 지워진 구독에 승인을 요청하지 않는다")
    void renewalAfterWithdrawalAsksNoApproval() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        before.put("lastPayment", () -> profiles.withdraw(user));

        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.calls).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM billing_payments WHERE kind='renewal'", Integer.class)).isZero();
        assertThat(subscription()).startsWith("expired ");
        assertThat(refunds).isEmpty();
        assertThat(worker.runOnce()).isFalse();
        assertEveryChargeIsServedOrRefunded();
    }

    @Test
    @DisplayName("자동결제 승인을 기다리는 사이에 탈퇴하면 그 주문을 환불 대상으로 한 번 알리고, 스케줄러는 다시 알리지 않는다")
    void withdrawalDuringRenewalApprovalAlertsRefundOnce() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.during = order -> profiles.withdraw(user);

        assertThat(worker.runOnce()).isTrue();

        String renewal = toss.calls.getLast();
        assertThat(toss.charged()).hasSize(2).contains(renewal);
        assertThat(subscription()).startsWith("expired ");
        assertThat(refunds).containsExactly(new RefundNotifier.Refund(renewal, 3900));
        assertThat(effect(renewal)).isEqualTo("refund");
        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isFalse();
        assertThat(refunds).hasSize(1);
        assertEveryChargeIsServedOrRefunded();
    }

    @Test
    @DisplayName("past_due 재시도 승인을 기다리는 사이에 해지로 구독이 끝나면, 나간 돈은 구독 기간이 되거나 환불 대상으로 알린다")
    void cancelDuringRetryApprovalIsServedOrRefunded() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.decide = order -> "declined";
        worker.runOnce();
        assertThat(subscription()).startsWith("past_due ");
        clock.advance(Duration.ofDays(1).plusMinutes(1));
        toss.decide = order -> "charged";
        toss.during = order -> service.cancel(user);

        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.charged()).hasSize(2);
        clock.advance(Duration.ofMinutes(11));
        while (worker.runOnce()) {
            clock.advance(Duration.ofMinutes(11));
        }
        assertEveryChargeIsServedOrRefunded();
    }

    // ---- 첫 결제와 서버 멈춤 ----

    @Test
    @DisplayName("첫 결제를 done 으로 적고 activate 전에 서버가 멈추면, 10분 뒤 스케줄러가 다시 집어 구독을 연다")
    void serverStopBetweenDoneAndActivateIsRecovered() {
        String c1 = open("subscribe");
        before.put("activate", () -> {
            throw new Error("server stopped");
        });
        assertThatThrownBy(() -> complete(c1)).hasMessage("server stopped");
        String first = toss.calls.getLast();
        assertThat(effect(first)).isEqualTo("pending");

        clock.advance(Duration.ofMinutes(5));
        assertThat(worker.runOnce()).as("살아 있는 서버가 효과를 낼 시간은 건드리지 않는다").isFalse();
        clock.advance(Duration.ofMinutes(6));
        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.charged()).containsExactly(first);
        assertThat(subscription()).startsWith("active ");
        assertThat(jdbc.queryForObject("""
                SELECT s.current_period_start = p.period_start AND s.current_period_end = p.period_end
                FROM billing_subscriptions s JOIN billing_payments p ON p.subscription_id = s.id WHERE p.order_id=?
                """, Boolean.class, first)).isTrue();
        assertThat(service.pro(user)).isTrue();
        assertThat(effect(first)).isEqualTo("served");
        assertThat(refunds).isEmpty();
        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isFalse();
    }

    @Test
    @DisplayName("activate 를 쓰고 효과를 적기 전에 서버가 멈춘 뒤 탈퇴해도, 이미 열렸던 기간이라 환불 대상으로 알리지 않는다")
    void serverStopAfterActivateThenWithdrawalIsServed() {
        String c1 = open("subscribe");
        before.put("settlePayment", () -> {
            throw new Error("server stopped");
        });
        assertThatThrownBy(() -> complete(c1)).hasMessage("server stopped");
        assertThat(subscription()).startsWith("active ");
        profiles.withdraw(user);

        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isTrue();

        assertThat(effect(toss.calls.getLast())).isEqualTo("served");
        assertThat(refunds).isEmpty();
    }

    @Test
    @DisplayName("첫 결제를 done 으로 적고 멈춘 사이에 탈퇴하면, 스케줄러가 다시 집어 환불 대상으로 한 번 알린다")
    void serverStopThenWithdrawalAlertsRefundOnce() {
        String c1 = open("subscribe");
        before.put("activate", () -> {
            throw new Error("server stopped");
        });
        assertThatThrownBy(() -> complete(c1)).hasMessage("server stopped");
        String first = toss.calls.getLast();
        profiles.withdraw(user);

        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isTrue();
        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isFalse();

        assertThat(refunds).containsExactly(new RefundNotifier.Refund(first, 3900));
        assertThat(effect(first)).isEqualTo("refund");
        assertThat(subscription()).startsWith("expired ");
        assertEveryChargeIsServedOrRefunded();
    }

    @Test
    @DisplayName("결과를 모르던 첫 결제를 재확인해 DONE 을 받고 activate 전에 멈춰도, 스케줄러가 다시 집어 구독을 연다")
    void recheckedFirstPaymentStopBeforeActivateIsRecovered() {
        String c1 = open("subscribe");
        toss.lose = true;
        assertThat(complete(c1)).isEqualTo(SubscriptionService.Result.UNKNOWN);
        toss.lose = false;
        clock.advance(Duration.ofMinutes(11));
        before.put("activate", () -> {
            throw new Error("server stopped");
        });
        assertThatThrownBy(() -> worker.runOnce()).hasMessage("server stopped");

        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.charged()).hasSize(1);
        assertThat(subscription()).startsWith("active ");
        assertThat(refunds).isEmpty();
        assertEveryChargeIsServedOrRefunded();
    }

    // ---- 도우미 ----

    private void subscribeActive() {
        assertThat(complete(open("subscribe"))).isEqualTo(SubscriptionService.Result.DONE);
        assertThat(subscription()).startsWith("active ");
    }

    /** 창을 열고 state 를 돌려준다. */
    private String open(String purpose) {
        String url = service.startCheckout(user, false, purpose, "monthly").checkoutUrl();
        return url.substring(url.lastIndexOf('/') + 1);
    }

    private SubscriptionService.Result complete(String state) {
        String customerKey = service.page(state).orElseThrow().customerKey();
        return service.complete(state, customerKey, "auth_" + UUID.randomUUID());
    }

    /** "<상태> <기간 끝>" */
    private String subscription() {
        return jdbc.queryForObject("SELECT status || ' ' || coalesce(current_period_end::text,'-') FROM billing_subscriptions "
                + "WHERE user_id=?", String.class, user);
    }

    private String effect(String orderId) {
        return jdbc.queryForObject("SELECT effect FROM billing_payments WHERE order_id=?", String.class, orderId);
    }

    /** 토스에서 돈이 나간 주문마다: 장부가 done 이고, 환불 알림이 나갔으면 effect 가 refund, 아니면 served 다. */
    private void assertEveryChargeIsServedOrRefunded() {
        for (String order : toss.charged()) {
            boolean refunded = refunds.stream().anyMatch(refund -> refund.orderId().equals(order));
            assertThat(jdbc.queryForObject("SELECT status FROM billing_payments WHERE order_id=?", String.class, order))
                    .as("장부 %s", order).isEqualTo("done");
            assertThat(effect(order)).as("효과 %s", order).isEqualTo(refunded ? "refund" : "served");
        }
    }

    /** 토스: 주문마다 처음 받은 요청에서 결과를 정하고, 같은 주문은 같은 결과를 다시 준다. */
    static final class Toss implements AppBillingGateway {
        final Map<String, String> decided = new HashMap<>();
        final List<String> calls = new ArrayList<>();
        Function<String, String> decide = order -> "charged";
        Consumer<String> during;
        boolean lose;
        int keys;

        List<String> charged() {
            return decided.entrySet().stream().filter(e -> "charged".equals(e.getValue())).map(Map.Entry::getKey).toList();
        }

        @Override
        public PgReviewGateway.IssuedKey issue(String authKey, String customerKey) {
            return new PgReviewGateway.IssuedKey("bk_" + (++keys), "신한", "43301234****123*");
        }

        @Override
        public PgReviewGateway.Approval approve(String billingKey, String customerKey, String orderId, long amount,
                String orderName, String customerEmail, String idempotencyKey) {
            calls.add(orderId);
            String result = decided.computeIfAbsent(orderId, decide);
            Consumer<String> hook = during;
            during = null;
            if (hook != null) {
                hook.accept(orderId);
            }
            if (lose) {
                throw new GatewayException(GatewayException.Outcome.UNKNOWN, "gateway_timeout");
            }
            if ("declined".equals(result)) {
                throw new GatewayException(GatewayException.Outcome.REJECTED, "REJECT_CARD_PAYMENT");
            }
            return new PgReviewGateway.Approval("DONE", orderId, amount, "2026-11-02T10:00:00+09:00");
        }
    }
}
