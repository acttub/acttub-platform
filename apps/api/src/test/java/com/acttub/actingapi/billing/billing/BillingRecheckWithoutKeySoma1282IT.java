package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 결과 모르는 결제를 다시 물을 때 빌링키가 지워졌으면 토스에 주문 ID 로 조회한다(SOMA-1282, billing-model-check 의
 * LedgerMatchesToss). 실제 서비스와 실제 PostgreSQL 로 TLC 위반 경로를 걷는다. 겹치는 요청은 스레드 대신 토스 승인 중에 다른 요청을
 * 끝까지 돌려 만든다. 서비스 메서드에는 트랜잭션이 없고 저장소 메서드마다 따로 커밋하므로 두 스레드가 그 순서로 도는 것과 같다.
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
class BillingRecheckWithoutKeySoma1282IT {
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    BillingRepository repository;
    @Autowired
    BillingSettings settings;
    @Autowired
    BillingKeyCipher cipher;
    @Autowired
    MutableClock clock;
    @Autowired
    ProfileService profiles;

    final Toss toss = new Toss();
    SubscriptionService service;
    RenewalWorker worker;
    UUID user;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        clock.set(Instant.parse("2026-11-02T01:00:00Z"));
        user = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status,email) VALUES (?,'active',?)", user, user + "@example.test");
        service = new SubscriptionService(settings, repository, toss, cipher, clock, mail -> { }, RefundNotifier.NONE);
        worker = new RenewalWorker(service, repository, clock);
    }

    @Test
    @DisplayName("자동결제 응답을 잃은 사이 탈퇴하면, 재확인은 승인하지 않고 주문 ID 로 조회해 토스의 결과(done)를 적는다")
    void renewalWithdrawnWhileApprovalLostIsLookedUp() {
        String order = renewalLostWhileWithdrawing();

        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isTrue();

        assertThat(toss.decided.get(order)).isEqualTo("charged");
        assertThat(ledger(order)).isEqualTo("done");
        assertThat(toss.calls).filteredOn(order::equals).hasSize(1);
        assertThat(toss.lookups).containsExactly(order);
        assertLedgerMatchesToss();
    }

    @Test
    @DisplayName("한 창의 첫 결제 거절이 다른 창의 키를 지워도, 그 창의 결과 모르는 첫 결제를 조회해 done 으로 적고 구독을 연다")
    void firstPaymentWhoseKeyAnotherCheckoutDroppedIsLookedUp() {
        String c1 = open();
        String c2 = open();
        toss.outcomes.addAll(List.of("charged", "declined"));
        toss.during = order -> assertThat(complete(c2)).isEqualTo(SubscriptionService.Result.FAILED);
        toss.lose = true;
        assertThat(complete(c1)).isEqualTo(SubscriptionService.Result.UNKNOWN);
        String first = toss.calls.getFirst();
        String declined = toss.calls.getLast();
        assertThat(ledger(first)).isEqualTo("unknown");
        assertThat(ledger(declined)).isEqualTo("failed");
        assertThat(billingKey()).isNull();

        clock.advance(Duration.ofMinutes(11));
        assertThat(worker.runOnce()).isTrue();

        assertThat(ledger(first)).isEqualTo("done");
        assertThat(toss.calls).filteredOn(first::equals).hasSize(1);
        assertThat(toss.lookups).containsExactly(first);
        assertThat(jdbc.queryForObject("SELECT status FROM billing_subscriptions WHERE user_id=?", String.class, user))
                .isEqualTo("active");
        assertLedgerMatchesToss();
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
        assertLedgerMatchesToss();
    }

    // ---- 도우미 ----

    /** 구독하고 한 기간 뒤 자동결제 승인 중에 탈퇴한다. 토스는 결제했고 응답은 잃었다. 그 주문 ID 를 돌려준다. */
    private String renewalLostWhileWithdrawing() {
        assertThat(complete(open())).isEqualTo(SubscriptionService.Result.DONE);
        clock.advance(Duration.ofDays(31));
        toss.during = order -> profiles.withdraw(user);
        toss.lose = true;
        assertThat(worker.runOnce()).isTrue();
        String order = toss.calls.getLast();
        assertThat(ledger(order)).isEqualTo("unknown");
        assertThat(billingKey()).isNull();
        return order;
    }

    /** 장부의 done·failed 가 토스의 결과와 같다(LedgerMatchesToss). */
    private void assertLedgerMatchesToss() {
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

    private String ledger(String order) {
        return jdbc.queryForObject("SELECT status FROM billing_payments WHERE order_id=?", String.class, order);
    }

    private String billingKey() {
        return jdbc.queryForObject("SELECT billing_key FROM billing_subscriptions WHERE user_id=?", String.class, user);
    }

    /** 구독 창을 열고 state 를 돌려준다. */
    private String open() {
        String url = service.startCheckout(user, false, "subscribe", "monthly").checkoutUrl();
        return url.substring(url.lastIndexOf('/') + 1);
    }

    private SubscriptionService.Result complete(String state) {
        String customerKey = service.page(state).orElseThrow().customerKey();
        return service.complete(state, customerKey, "auth_" + UUID.randomUUID());
    }

    /** 토스: 주문마다 처음 받은 승인 요청에서 결과를 정하고, 같은 주문은 같은 결과를 다시 준다. 조회는 정한 결과를 읽기만 한다. */
    static final class Toss implements AppBillingGateway {
        final Map<String, String> decided = new HashMap<>();
        final Map<String, Long> amounts = new HashMap<>();
        final List<String> calls = new ArrayList<>();
        final List<String> lookups = new ArrayList<>();
        /** 새 주문의 결과를 차례로 꺼낸다. 비면 charged. */
        final Deque<String> outcomes = new ArrayDeque<>();
        Consumer<String> during;
        /** 다음 승인 요청 하나의 응답을 잃는다(그 요청 중에 돈 다른 요청의 응답은 잃지 않는다). */
        boolean lose;
        boolean lookupNotFound;
        int keys;

        @Override
        public PgReviewGateway.IssuedKey issue(String authKey, String customerKey) {
            return new PgReviewGateway.IssuedKey("bk_" + (++keys), "신한", "43301234****123*");
        }

        @Override
        public PgReviewGateway.Approval approve(String billingKey, String customerKey, String orderId, long amount,
                String orderName, String customerEmail, String idempotencyKey) {
            calls.add(orderId);
            String result = decided.computeIfAbsent(orderId, order -> outcomes.isEmpty() ? "charged" : outcomes.pop());
            amounts.putIfAbsent(orderId, amount);
            boolean lost = lose;
            lose = false;
            Consumer<String> hook = during;
            during = null;
            if (hook != null) {
                hook.accept(orderId);
            }
            if (lost) {
                throw new GatewayException(GatewayException.Outcome.UNKNOWN, "gateway_timeout");
            }
            if ("declined".equals(result)) {
                throw new GatewayException(GatewayException.Outcome.REJECTED, "REJECT_CARD_PAYMENT");
            }
            return new PgReviewGateway.Approval("DONE", orderId, amount, "2026-11-02T10:00:00+09:00");
        }

        @Override
        public PgReviewGateway.Approval lookup(String orderId) {
            lookups.add(orderId);
            String result = decided.get(orderId);
            if (result == null || lookupNotFound) {
                throw new GatewayException(GatewayException.Outcome.UNKNOWN, "NOT_FOUND_PAYMENT");
            }
            boolean charged = "charged".equals(result);
            return new PgReviewGateway.Approval(charged ? "DONE" : "ABORTED", orderId, amounts.get(orderId),
                    charged ? "2026-11-02T10:00:00+09:00" : null);
        }
    }
}
