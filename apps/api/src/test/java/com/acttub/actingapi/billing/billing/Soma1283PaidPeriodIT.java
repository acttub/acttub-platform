package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.acttub.actingapi.billing.billing.app.AppBillingGateway;
import com.acttub.actingapi.billing.billing.app.BillingKeyCipher;
import com.acttub.actingapi.billing.billing.app.BillingRepository;
import com.acttub.actingapi.billing.billing.app.BillingSettings;
import com.acttub.actingapi.billing.billing.app.CheckoutService;
import com.acttub.actingapi.billing.billing.app.PgReviewGateway.GatewayException;
import com.acttub.actingapi.billing.billing.app.PgReviewGateway;
import com.acttub.actingapi.billing.billing.app.RefundNotifier;
import com.acttub.actingapi.billing.billing.app.RenewalWorker;
import com.acttub.actingapi.billing.billing.app.WebBilling;
import com.acttub.actingapi.support.MutableClock;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * SOMA-1283: 자동결제와 해지·결과 모름 재확인·카드 바꾸기가 겹쳐도 결제된 기간이 남는다(billing-model-check 의 PaidProKept). 실제
 * 서비스와 실제 PostgreSQL 로 billing-model-check 의 재현 경로(renewal_cancel·renewal_two_servers·change_card)를 걷는다.
 *
 * <p>겹치는 요청은 스레드 대신, 한 요청이 저장소 메서드에 들어가기 직전({@link #before})에 다른 요청을 끝까지 돌려 만든다. 서비스
 * 메서드에는 트랜잭션이 없고 저장소 메서드마다 따로 커밋하므로 두 스레드가 그 순서로 도는 것과 같다. 점유(5분)가 지난 뒤의 겹침은
 * 고리 안에서 시계를 6분 넘겨 만든다 — 그때는 점유가 아니라 조건부 쓰기가 결제된 기간을 지킨다.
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
class Soma1283PaidPeriodIT {
    private static final Duration PAST_LEASE = Duration.ofMinutes(6);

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

    final Map<String, Runnable> before = new HashMap<>();
    final Toss toss = new Toss();
    final List<RefundNotifier.Refund> refunds = new ArrayList<>();
    WebBilling service;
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
        service = new WebBilling(settings, repository, toss, cipher, clock, mail -> { }, new RefundNotifier() {
            @Override
            public void refundNeeded(Refund refund) {
                refunds.add(refund);
            }

            @Override
            public void resultUnknown(Refund payment) {
            }
        });
        worker = new RenewalWorker(service.payments, repository, clock);
    }

    // ---- 해지 (renewal_cancel) ----

    @Test
    @DisplayName("past_due 해지가 상태를 읽은 뒤 재시도가 결제되면, 해지는 그 기간을 지우지 않고 결제된 구독을 해지 예약으로 바꾼다")
    void cancelOfPastDueKeepsAPeriodPaidMeanwhile() {
        subscribeActive();
        failRenewal();
        clock.advance(Duration.ofDays(1).plusMinutes(1));
        toss.decide = order -> "charged";
        before.put("expire", () -> assertThat(worker.runOnce()).isTrue());

        assertThat(service.cancel(user).status()).isEqualTo("canceled");

        assertThat(paidRenewals()).isEqualTo(1);
        assertThat(status()).isEqualTo("canceled");
        assertThat(periodEnd()).isAfter(clock.instant().plus(Duration.ofDays(20)));
        assertThat(service.pro(user)).isTrue();
        assertThat(refunds).isEmpty();
    }

    @Test
    @DisplayName("active 해지가 상태를 읽은 뒤 자동결제가 거절돼 past_due 가 되면, 해지는 다시 읽어 바로 끝내고 더 결제하지 않는다")
    void cancelOfActiveIsNotLostWhenTheRenewalFailsMeanwhile() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.decide = order -> "declined";
        before.put("cancel", () -> assertThat(worker.runOnce()).isTrue());

        assertThat(service.cancel(user).status()).isEqualTo("expired");

        clock.advance(Duration.ofDays(2));
        assertThat(worker.runOnce()).isFalse();
        assertThat(toss.calls).hasSize(2);
        assertThat(service.pro(user)).isFalse();
    }

    // ---- 결과 모름 재확인 (renewal_two_servers) ----

    @Test
    @DisplayName("재확인이 구독을 점유하므로, 거절을 적고 반영하기 전에 스케줄러가 그 구독을 집어 결제하지 않는다")
    void recheckHoldsTheSubscriptionAgainstTheScheduler() {
        loseFirstRenewalThenDeclineIt();
        before.put("markPastDue", () -> assertThat(worker.runOnce()).as("재확인이 점유한 구독").isFalse());
        assertThat(worker.runOnce()).isTrue();
        assertThat(status()).isEqualTo("past_due");

        clock.advance(Duration.ofDays(1).plusMinutes(1));
        assertThat(worker.runOnce()).isTrue();

        assertThat(paidRenewals()).isEqualTo(1);
        assertThat(status()).isEqualTo("active");
        assertThat(periodEnd()).isAfter(clock.instant().plus(Duration.ofDays(20)));
        assertThat(service.pro(user)).isTrue();
    }

    @Test
    @DisplayName("재확인의 점유가 지난 뒤 다른 서버가 결제해도, 재확인의 낡은 거절은 결제된 구독을 past_due 로 되돌리지 않는다")
    void staleRecheckDoesNotMarkAPaidSubscriptionPastDue() {
        loseFirstRenewalThenDeclineIt();
        before.put("markPastDue", () -> {
            clock.advance(PAST_LEASE);
            assertThat(worker.runOnce()).isTrue();
        });
        assertThat(worker.runOnce()).isTrue();

        assertThat(paidRenewals()).isEqualTo(1);
        assertThat(status()).isEqualTo("active");
        assertThat(periodEnd()).isAfter(clock.instant().plus(Duration.ofDays(20)));
        assertThat(service.pro(user)).isTrue();
    }

    // ---- 카드 바꾸기의 즉시 재시도 (change_card) ----

    @Test
    @DisplayName("카드 바꾸기의 즉시 재시도가 구독을 점유하므로, 그 실패를 반영하기 전에 스케줄러가 그 구독을 집어 결제하지 않는다")
    void cardChangeRetryHoldsTheSubscriptionAgainstTheScheduler() {
        subscribeActive();
        failRenewal();
        clock.advance(Duration.ofDays(1).plusMinutes(1));
        String card = open("change_card");
        toss.decide = order -> order.endsWith("-2") ? "declined" : "charged";
        before.put("markPastDue", () -> assertThat(worker.runOnce()).as("카드 재시도가 점유한 구독").isFalse());
        assertThat(complete(card)).isEqualTo(CheckoutService.Result.FAILED);
        assertThat(status()).isEqualTo("past_due");

        clock.advance(Duration.ofDays(1).plusMinutes(1));
        assertThat(worker.runOnce()).isTrue();

        assertThat(paidRenewals()).isEqualTo(1);
        assertThat(status()).isEqualTo("active");
        assertThat(periodEnd()).isAfter(clock.instant().plus(Duration.ofDays(20)));
        assertThat(service.pro(user)).isTrue();
    }

    @Test
    @DisplayName("카드 재시도의 점유가 지난 뒤 스케줄러가 결제해도, 카드 재시도의 낡은 실패는 결제된 구독을 past_due 로 되돌리지 않는다")
    void staleCardChangeRetryDoesNotMarkAPaidSubscriptionPastDue() {
        subscribeActive();
        failRenewal();
        clock.advance(Duration.ofDays(1).plusMinutes(1));
        String card = open("change_card");
        toss.decide = order -> order.endsWith("-2") ? "declined" : "charged";
        before.put("markPastDue", () -> {
            clock.advance(PAST_LEASE);
            assertThat(worker.runOnce()).isTrue();
        });
        assertThat(complete(card)).isEqualTo(CheckoutService.Result.FAILED);

        assertThat(paidRenewals()).isEqualTo(1);
        assertThat(status()).isEqualTo("active");
        assertThat(periodEnd()).isAfter(clock.instant().plus(Duration.ofDays(20)));
        assertThat(service.pro(user)).isTrue();
    }

    @Test
    @DisplayName("다른 서버가 구독을 점유하고 있으면 카드 바꾸기는 카드만 바꾸고 바로 결제하지 않으며, 결과를 모른다고 답한다")
    void cardChangeDoesNotRetryWhileAnotherServerHoldsTheSubscription() {
        subscribeActive();
        failRenewal();
        clock.advance(Duration.ofDays(1).plusMinutes(1));
        String card = open("change_card");
        UUID subscription = jdbc.queryForObject("SELECT id FROM billing_subscriptions WHERE user_id=?", UUID.class, user);
        assertThat(realRepository.claim(subscription, clock.instant(), Duration.ofMinutes(5))).isTrue();
        int calls = toss.calls.size();

        assertThat(complete(card)).isEqualTo(CheckoutService.Result.UNKNOWN);

        assertThat(toss.calls).hasSize(calls);
        assertThat(status()).isEqualTo("past_due");
        assertThat(jdbc.queryForObject("SELECT lease_until FROM billing_subscriptions WHERE id=?", OffsetDateTime.class,
                subscription)).as("남의 점유를 풀지 않는다").isNotNull();
    }

    // ---- 도우미 ----

    private void subscribeActive() {
        assertThat(complete(open("subscribe"))).isEqualTo(CheckoutService.Result.DONE);
        assertThat(status()).isEqualTo("active");
    }

    /** 첫 기간이 끝난 뒤 자동결제 1회째가 거절돼 past_due(재시도 1회째)가 된다. */
    private void failRenewal() {
        clock.advance(Duration.ofDays(31));
        toss.decide = order -> "declined";
        assertThat(worker.runOnce()).isTrue();
        assertThat(status()).isEqualTo("past_due");
    }

    /** 자동결제 1회째의 응답을 잃고(unknown) 10분 넘게 지난다. 그 주문은 토스에서 거절이고, 다음 시도부터는 결제된다. */
    private void loseFirstRenewalThenDeclineIt() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.decide = order -> "declined";
        toss.lose = true;
        assertThat(worker.runOnce()).isTrue();
        clock.advance(Duration.ofMinutes(11));
        toss.lose = false;
        toss.decide = order -> order.endsWith("-1") ? "declined" : "charged";
    }

    /** 창을 열고 state 를 돌려준다. */
    private String open(String purpose) {
        String url = service.startCheckout(user, false, purpose, "monthly").checkoutUrl();
        return url.substring(url.lastIndexOf('/') + 1);
    }

    private CheckoutService.Result complete(String state) {
        String customerKey = service.page(state).orElseThrow().customerKey();
        return service.complete(state, customerKey, "auth_" + UUID.randomUUID());
    }

    private String status() {
        return jdbc.queryForObject("SELECT status FROM billing_subscriptions WHERE user_id=?", String.class, user);
    }

    private Instant periodEnd() {
        return jdbc.queryForObject("SELECT current_period_end FROM billing_subscriptions WHERE user_id=?",
                OffsetDateTime.class, user).toInstant();
    }

    private int paidRenewals() {
        return jdbc.queryForObject("SELECT count(*) FROM billing_payments WHERE kind='renewal' AND status='done'",
                Integer.class);
    }

    /** 토스: 주문마다 처음 받은 요청에서 결과를 정하고, 같은 주문은 같은 결과를 다시 준다. */
    static final class Toss implements AppBillingGateway {
        final Map<String, String> decided = new HashMap<>();
        final List<String> calls = new ArrayList<>();
        Function<String, String> decide = order -> "charged";
        boolean lose;
        int keys;

        @Override
        public PgReviewGateway.IssuedKey issue(String authKey, String customerKey) {
            return new PgReviewGateway.IssuedKey("bk_" + (++keys), "신한", "43301234****123*");
        }

        @Override
        public PgReviewGateway.Approval approve(String billingKey, String customerKey, String orderId, long amount,
                String orderName, String customerEmail, String idempotencyKey) {
            calls.add(orderId);
            String result = decided.computeIfAbsent(orderId, decide);
            if (lose) {
                throw new GatewayException(GatewayException.Outcome.UNKNOWN, "gateway_timeout");
            }
            if ("declined".equals(result)) {
                throw new GatewayException(GatewayException.Outcome.REJECTED, "REJECT_CARD_PAYMENT");
            }
            return new PgReviewGateway.Approval("DONE", orderId, amount, "2026-11-02T10:00:00+09:00");
        }

        @Override
        public PgReviewGateway.Approval lookup(String orderId) {
            String result = decided.get(orderId);
            if (result == null) {
                throw new GatewayException(GatewayException.Outcome.UNKNOWN, ORDER_NOT_FOUND);
            }
            return new PgReviewGateway.Approval("charged".equals(result) ? "DONE" : "ABORTED", orderId, 3900,
                    "2026-11-02T10:00:00+09:00");
        }
    }
}
