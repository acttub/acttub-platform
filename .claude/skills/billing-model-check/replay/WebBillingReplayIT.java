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
 * billing-model-check 의 TLC 위반 경로를 실제 서비스·실제 PostgreSQL 로 걷는 재현 테스트. 저장소의 테스트가 아니다 — 쓸 때
 * {@code apps/api/src/test/java/com/acttub/actingapi/billing/billing/} 에 복사해 돌리고, 커밋하지 않는다(SKILL.md 「진짜 결함인지
 * 가리기」).
 *
 * <p>겹치는 요청은 스레드 대신, 한 요청이 저장소 메서드나 토스 승인에 들어가기 직전에 다른 요청을 끝까지 돌려 만든다. 서비스
 * 메서드에는 트랜잭션이 없고 저장소 메서드마다 따로 커밋하므로 두 스레드가 그 순서로 도는 것과 같다. {@link #before} 는 저장소
 * 메서드 이름에 한 번 거는 고리, {@link Toss#during} 은 승인 요청 한 번에 거는 고리다.
 *
 * <p>단언은 동기화 커밋의 코드가 내는 결과(결함)를 적는다. 결함을 고치면 그 테스트의 단언을 뒤집어 고친 PR 의 통합 테스트로 옮긴다.
 * 결함마다 Jira 이슈: NoDoubleCharge SOMA-1281, LedgerMatchesToss SOMA-1282, PaidProKept SOMA-1283,
 * PaidIsServedOrRefunded SOMA-1284.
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
class WebBillingReplayIT {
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

    @Test
    @DisplayName("NoDoubleCharge: 창 둘의 콜백이 둘 다 expired 를 읽고 첫 결제를 두 번 승인한다")
    void twoCheckoutsChargeTheFirstPeriodTwice() {
        String c1 = open("subscribe");
        String c2 = open("subscribe");
        toss.during = order -> complete(c2);
        assertThat(complete(c1)).isEqualTo(SubscriptionService.Result.DONE);

        assertThat(toss.charged()).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM billing_payments WHERE kind='first' AND status='done'",
                Integer.class)).isEqualTo(2);
        assertThat(refunds).isEmpty();
    }

    @Test
    @DisplayName("LedgerMatchesToss: 승인 응답을 잃은 사이 탈퇴하면, 재확인이 토스에 묻지 않고 failed 로 적는다")
    void recheckWithoutKeyWritesFailedWithoutAskingToss() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.during = order -> profiles.withdraw(user);
        toss.lose = true;
        assertThat(worker.runOnce()).isTrue();
        String order = toss.calls.getLast();

        clock.advance(Duration.ofMinutes(11));
        toss.lose = false;
        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.decided.get(order)).isEqualTo("charged");
        assertThat(toss.calls.stream().filter(order::equals)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT status || ' ' || failure_code FROM billing_payments WHERE order_id=?",
                String.class, order)).isEqualTo("failed billing_key_missing");
        assertThat(refunds).isEmpty();
    }

    @Test
    @DisplayName("PaidIsServedOrRefunded: 스케줄러가 구독을 읽은 뒤 탈퇴하면, 탈퇴한 사람의 카드로 결제하고 환불 알림이 없다")
    void renewalAfterWithdrawalChargesWithoutRefundAlert() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        before.put("lastPayment", () -> profiles.withdraw(user));
        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.charged()).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id=?", String.class, user)).isNotEqualTo("active");
        assertThat(subscription()).startsWith("expired ");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM billing_payments WHERE kind='renewal' AND status='done'",
                Integer.class)).isEqualTo(1);
        assertThat(refunds).isEmpty();
    }

    @Test
    @DisplayName("PaidProKept: past_due 해지가 상태를 읽은 뒤 재시도가 성공하면, 해지의 expire 가 방금 결제된 기간을 지운다")
    void cancelOfPastDueErasesAPeriodPaidMeanwhile() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.decide = order -> "declined";
        worker.runOnce();
        assertThat(subscription()).startsWith("past_due ");
        clock.advance(Duration.ofDays(1).plusMinutes(1));
        toss.decide = order -> "charged";
        before.put("expire", () -> assertThat(worker.runOnce()).isTrue());
        service.cancel(user);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM billing_payments WHERE kind='renewal' AND status='done'",
                Integer.class)).isEqualTo(1);
        assertThat(subscription()).startsWith("expired ");
        assertThat(service.pro(user)).isFalse();
        assertThat(refunds).isEmpty();
    }

    @Test
    @DisplayName("PaidProKept: 재확인이 낡은 구독으로 markPastDue 를 쓰는 사이 다른 시도가 결제되면, 결제된 구독이 past_due 가 된다")
    void staleRecheckMarksAPaidSubscriptionPastDue() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.decide = order -> "declined";
        toss.lose = true;
        worker.runOnce();
        clock.advance(Duration.ofMinutes(11));
        toss.lose = false;
        toss.decide = order -> order.endsWith("-1") ? "declined" : "charged";
        before.put("markPastDue", () -> assertThat(worker.runOnce()).isTrue());
        assertThat(worker.runOnce()).isTrue();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM billing_payments WHERE kind='renewal' AND status='done'",
                Integer.class)).isEqualTo(1);
        assertThat(subscription()).startsWith("past_due ");
        assertThat(jdbc.queryForObject("SELECT current_period_end FROM billing_subscriptions WHERE user_id=?",
                java.time.OffsetDateTime.class, user).toInstant()).isAfter(clock.instant().plus(Duration.ofDays(20)));
        assertThat(service.pro(user)).isFalse();
    }

    @Test
    @DisplayName("PaidProKept: 카드 바꾸기의 즉시 재시도와 스케줄러가 겹치면, 낡은 실패가 결제된 구독을 past_due 로 되돌린다")
    void cardChangeRetryOverlapsTheScheduler() {
        subscribeActive();
        clock.advance(Duration.ofDays(31));
        toss.decide = order -> "declined";
        worker.runOnce();
        clock.advance(Duration.ofDays(1).plusMinutes(1));
        String card = open("change_card");
        toss.decide = order -> order.endsWith("-2") ? "declined" : "charged";
        before.put("markPastDue", () -> assertThat(worker.runOnce()).isTrue());
        assertThat(complete(card)).isEqualTo(SubscriptionService.Result.FAILED);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM billing_payments WHERE kind='renewal' AND status='done'",
                Integer.class)).isEqualTo(1);
        assertThat(subscription()).startsWith("past_due ");
        assertThat(jdbc.queryForObject("SELECT current_period_end FROM billing_subscriptions WHERE user_id=?",
                java.time.OffsetDateTime.class, user).toInstant()).isAfter(clock.instant().plus(Duration.ofDays(20)));
        assertThat(service.pro(user)).isFalse();
    }

    @Test
    @DisplayName("PaidIsServedOrRefunded: 첫 결제를 done 으로 적고 activate 전에 서버가 멈추면, 아무도 다시 집지 않는다")
    void serverStopBetweenDoneAndActivateIsNeverRecovered() {
        String c1 = open("subscribe");
        before.put("activate", () -> {
            throw new Error("server stopped");
        });
        assertThatThrownBy(() -> complete(c1)).hasMessage("server stopped");

        for (int i = 0; i < 3; i++) {
            clock.advance(Duration.ofHours(1));
            assertThat(worker.runOnce()).isFalse();
        }
        assertThat(toss.charged()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT status FROM billing_payments WHERE kind='first'", String.class))
                .isEqualTo("done");
        assertThat(subscription()).startsWith("expired ");
        assertThat(service.pro(user)).isFalse();
        assertThat(refunds).isEmpty();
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
