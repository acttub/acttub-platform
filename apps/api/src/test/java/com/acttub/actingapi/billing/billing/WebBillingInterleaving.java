package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.acttub.actingapi.account.profile.app.ProfileService;
import com.acttub.actingapi.billing.billing.app.AppBillingGateway;
import com.acttub.actingapi.billing.billing.app.BillingKeyCipher;
import com.acttub.actingapi.billing.billing.app.BillingMailer;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 웹 토스 결제의 겹친 요청을 스레드 없이 실제 서비스·실제 PostgreSQL 로 만드는 바탕. 한 요청이 저장소 메서드나 토스 승인에
 * 들어가기 직전에 다른 요청을 끝까지 돌린다. 서비스 메서드에는 트랜잭션이 없고 저장소 메서드마다 따로 커밋하므로 두 스레드가 그
 * 순서로 도는 것과 같다. 순서는 .claude/skills/billing-model-check 의 TLA+ 모델(WebBilling.tla)이 찾은 경로를 따른다.
 *
 * <p>고리는 셋이다. {@link #before} 는 저장소 메서드 이름(또는 환불 알림 {@code refundNeeded})에 한 번, {@link #preemptAt} 은 저장소 호출 순번에 한 번,
 * {@link Toss#during} 은 승인 요청 한 번에 건다. 고리마다 한 번만 돈다.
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
abstract class WebBillingInterleaving {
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
    Toss toss;
    List<RefundNotifier.Refund> refunds;
    /** 여러 번 물어도 결과를 모른다고 알린 결제. */
    List<RefundNotifier.Refund> stuck;
    List<BillingMailer.PaidMail> mails;
    WebBilling service;
    RenewalWorker worker;
    UUID user;
    /** 지금까지 부른 저장소 메서드 수. {@link #preemptAt} 번째 호출 직전에 {@link #preempt} 를 한 번 돌린다. */
    int calls;
    int preemptAt;
    Runnable preempt;

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        clock.set(Instant.parse("2026-11-02T01:00:00Z"));
        before.clear();
        toss = new Toss();
        refunds = new ArrayList<>();
        stuck = new ArrayList<>();
        mails = new ArrayList<>();
        calls = 0;
        preemptAt = 0;
        preempt = null;
        user = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status,email) VALUES (?,'active',?)", user, user + "@example.test");
        BillingRepository repository = (BillingRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {BillingRepository.class}, (proxy, method, args) -> {
                    calls++;
                    if (!runHook(method.getName()) && preempt != null && calls == preemptAt) {
                        Runnable hook = preempt;
                        preempt = null;
                        hook.run();
                    }
                    try {
                        return method.invoke(realRepository, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        service = new WebBilling(settings, repository, toss, cipher, clock, mails::add, new RefundNotifier() {
            @Override
            public void refundNeeded(Refund refund) {
                runHook("refundNeeded");
                refunds.add(refund);
            }

            @Override
            public void resultUnknown(Refund payment) {
                stuck.add(payment);
            }
        });
        worker = new RenewalWorker(service.payments, repository, clock);
    }

    private boolean runHook(String name) {
        Runnable hook = before.remove(name);
        if (hook != null) {
            hook.run();
        }
        return hook != null;
    }

    /** 다음에 그 저장소 메서드(또는 환불 알림 {@code refundNeeded})에 들어가기 직전에 서버가 멈춘다. */
    void stopServerBefore(String method) {
        before.put(method, () -> {
            throw new Error("server stopped");
        });
    }

    /** 창을 열고 state 를 돌려준다. */
    String open(String purpose) {
        String url = service.startCheckout(user, false, purpose, "monthly").checkoutUrl();
        return url.substring(url.lastIndexOf('/') + 1);
    }

    CheckoutService.Result complete(String state) {
        String customerKey = service.page(state).orElseThrow().customerKey();
        return service.complete(state, customerKey, "auth_" + UUID.randomUUID());
    }

    void subscribeActive() {
        assertThat(complete(open("subscribe"))).isEqualTo(CheckoutService.Result.DONE);
        assertThat(subscription()).startsWith("active ");
    }

    /** "<상태> <기간 끝>" */
    String subscription() {
        return jdbc.queryForObject("SELECT status || ' ' || coalesce(current_period_end::text,'-') FROM billing_subscriptions "
                + "WHERE user_id=?", String.class, user);
    }

    int payments(String kind, String status) {
        return jdbc.queryForObject("SELECT count(*) FROM billing_payments WHERE kind=? AND status=?", Integer.class, kind,
                status);
    }

    /**
     * 토스: 주문마다 처음 받은 요청에서 결과를 정하고, 같은 주문은 같은 결과를 다시 준다. 조회는 정한 결과를 읽기만 한다. 멱등 키는
     * 승인 주소와 함께 보고 그 주소에 빌링키가 들어가므로, 이미 승인한 주문을 다른 빌링키로 다시 보내면 {@code DUPLICATED_ORDER_ID} 다.
     */
    static final class Toss implements AppBillingGateway {
        final Map<String, String> decided = new HashMap<>();
        final Map<String, Long> amounts = new HashMap<>();
        final Map<String, String> askedWith = new HashMap<>();
        final List<String> calls = new ArrayList<>();
        final List<String> lookups = new ArrayList<>();
        /** 토스 관리자에서 환불한 주문과 그 뒤 조회에 나오는 상태. */
        final Map<String, String> refunded = new HashMap<>();
        Function<String, String> decide = order -> "charged";
        Consumer<String> during;
        /** 승인 응답을 잃는다(시간 초과). */
        boolean lose;
        /** 조회에서 토스가 주문을 모른다(404)고 답한다. */
        boolean lookupNotFound;
        /** 조회가 실패한다(토스 장애). */
        boolean lookupFails;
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
            amounts.putIfAbsent(orderId, amount);
            if (!billingKey.equals(askedWith.computeIfAbsent(orderId, order -> billingKey)) && "charged".equals(result)) {
                throw new GatewayException(GatewayException.Outcome.UNKNOWN, "DUPLICATED_ORDER_ID");
            }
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

        @Override
        public PgReviewGateway.Approval lookup(String orderId) {
            lookups.add(orderId);
            if (lookupFails) {
                throw new GatewayException(GatewayException.Outcome.UNKNOWN, "lookup_failed");
            }
            String result = decided.get(orderId);
            if (result == null || lookupNotFound) {
                throw new GatewayException(GatewayException.Outcome.UNKNOWN, "NOT_FOUND_PAYMENT");
            }
            boolean charged = "charged".equals(result);
            return new PgReviewGateway.Approval(refunded.getOrDefault(orderId, charged ? "DONE" : "ABORTED"), orderId, amounts.get(orderId),
                    charged ? "2026-11-02T10:00:00+09:00" : null);
        }
    }
}
