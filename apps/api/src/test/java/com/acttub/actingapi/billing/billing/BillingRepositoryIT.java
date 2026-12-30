package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.account.profile.app.ProfileService;
import com.acttub.actingapi.billing.billing.app.BillingRepository;
import com.acttub.actingapi.billing.billing.app.BillingRepository.Checkout;
import com.acttub.actingapi.billing.billing.app.BillingRepository.FirstPaymentOpening;
import com.acttub.actingapi.billing.billing.app.BillingRepository.PaidEffect;
import com.acttub.actingapi.billing.billing.app.BillingRepository.Payment;
import com.acttub.actingapi.billing.billing.domain.StoreState;
import com.acttub.actingapi.billing.billing.app.BillingRepository.Subscription;
import com.acttub.actingapi.billing.billing.domain.BillingRules;
import com.acttub.actingapi.support.SqlRecorder;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제 저장소({@code PostgresBillingRepository})가 내는 결과·멱등·경합·문장 수를 실제 PostgreSQL 에서 고정한다. 자기 표(구독·카드
 * 등록 창·결제·Pro 부여)만 쓰는 문장을 네이티브 SQL 에서 JPA 로 옮길 때 네이티브 구현에서 먼저 통과시킨 이 테스트가 그대로
 * 통과했다(apps/api/CONTRACT.md §5-9). 문장 테스트만 달라졌다 — 카드 저장과 창 집기의 {@code RETURNING} 을 같은 트랜잭션의 다시
 * 읽기로 나눠, 쓴 행이 있을 때 문장이 하나 는다. 다른 기능의 표를 쓰는 문장과 점유 조건부 갱신은 네이티브로 남겨 문장 테스트에서만
 * 본다.
 *
 * <p>HTTP 를 거친 카드 등록·결제·해지·갱신·스토어 웹훅·운영 화면은 {@link BillingEndpointIT}·{@link StoreBillingEndpointIT}·
 * {@link BillingAdminEndpointIT} 가 본다. 여기서는 그 테스트가 밟지 않는 행의 모든 칸과 시각의 정밀도, 상태를 바꾸는 문장마다
 * 같은 요청이 두 번 올 때(멱등)와 조건이 맞지 않을 때, 같은 행을 두 요청이 함께 바꿀 때(카드 등록 창 집기, 같은 사람의 첫 결제 열기, 해지, 해지와 갱신,
 * 같은 주문 번호의 결제 기록), 포트 메서드마다 나가는 문장을 본다.
 */
@SpringBootTest(properties = {
    "JWT_SECRET=test-secret",
    SqlRecorder.PROPERTY
})
class BillingRepositoryIT {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    BillingRepository billing;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    ProfileService profiles;

    private final Instant now = Instant.parse("2026-11-25T03:00:00Z");

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        SqlRecorder.STATEMENTS.get().clear();
    }

    // ---- 구독 읽기 ----

    @Test
    @DisplayName("find·findById 는 구독의 모든 칸을 읽는다. 없으면 비어 있다")
    void findReadsEveryColumn() {
        UUID user = member();
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO billing_subscriptions(id,user_id,status,provider,customer_key,billing_key,card_company,card_number,
                    amount,current_period_start,current_period_end,canceled_at,retry_count,next_retry_at,plan)
                VALUES (?,?,'past_due','toss','ck-1','k1:sealed','신한','4321-****',32500,?,?,?,2,?,'yearly')
                """, id, user, at(now.minus(Duration.ofDays(365))), at(now), at(now.minusSeconds(60)), at(now.plusSeconds(3600)));

        Subscription expected = new Subscription(id, user, BillingRules.Status.PAST_DUE, "ck-1", "k1:sealed", "신한",
                "4321-****", 32_500, now.minus(Duration.ofDays(365)), now, now.minusSeconds(60), 2, now.plusSeconds(3600),
                "toss", BillingRules.Plan.YEARLY);
        assertThat(billing.find(user)).contains(expected);
        assertThat(billing.findById(id)).contains(expected);
        assertThat(billing.find(UUID.randomUUID())).isEmpty();
        assertThat(billing.findById(UUID.randomUUID())).isEmpty();
    }

    @Test
    @DisplayName("grantEnd 는 지금 걸친 부여 가운데 가장 늦은 끝이다. 시작이 지금이면 들고 끝이 지금이면 빠진다. 다른 회원의 부여는 보지 않는다")
    void grantEndPicksTheLatestCurrentGrant() {
        UUID user = member();
        grant(user, now, now.plusSeconds(60));
        grant(user, now.minusSeconds(600), now.plusSeconds(120));
        grant(user, now.minusSeconds(600), now);
        grant(user, now.plusSeconds(1), now.plusSeconds(999));
        grant(member(), now.minusSeconds(600), now.plusSeconds(9_999));

        assertThat(billing.grantEnd(user, now)).contains(now.plusSeconds(120));
        assertThat(billing.grantEnd(user, now.plusSeconds(120))).as("끝과 같은 시각은 빠진다").contains(now.plusSeconds(999));
        assertThat(billing.grantEnd(user, now.plusSeconds(999))).isEmpty();
        assertThat(billing.grantEnd(member(), now)).isEmpty();
    }

    // ---- 카드 등록 창 ----

    @Test
    @DisplayName("openCheckout 은 모든 칸을 open 으로 적고, findOpenCheckout 은 시한 전의 open 창만 낸다")
    void openAndFindCheckout() {
        UUID user = member();
        Checkout checkout = checkout(user, "state-a", now.plusNanos(1_500).plusSeconds(600));

        billing.openCheckout(checkout);

        Checkout stored = new Checkout(checkout.id(), user, "state-a", BillingRules.Purpose.CHANGE_CARD, "ck-" + user,
                "order-" + checkout.id(), now.plusSeconds(600).plus(2, ChronoUnit.MICROS), BillingRules.Plan.YEARLY);
        assertThat(billing.findOpenCheckout("state-a", now)).contains(stored);
        assertThat(billing.findOpenCheckout("state-a", stored.expiresAt())).as("시한과 같은 시각은 지났다").isEmpty();
        assertThat(billing.findOpenCheckout("state-b", now)).isEmpty();
        assertThat(jdbc.queryForMap("SELECT status, result_code FROM billing_checkouts WHERE id=?", checkout.id()))
                .containsEntry("status", "open").containsEntry("result_code", null);
    }

    @Test
    @DisplayName("claimCheckout 은 시한 전의 open 창을 processing 으로 바꾸고 그 창을 낸다. 두 번째·시한 지난 창·없는 창은 비어 있다. finishCheckout 은 상태·결과·updated_at 을 적는다")
    void claimAndFinishCheckout() {
        UUID user = member();
        Checkout checkout = checkout(user, "state-claim", now.plusSeconds(600));
        billing.openCheckout(checkout);
        Checkout expired = checkout(user, "state-expired", now);
        billing.openCheckout(expired);

        assertThat(billing.claimCheckout("state-claim", now.plusNanos(999))).contains(checkout);
        assertThat(billing.claimCheckout("state-claim", now)).as("두 번째는 이미 processing").isEmpty();
        assertThat(billing.claimCheckout("state-expired", now)).isEmpty();
        assertThat(billing.claimCheckout("state-none", now)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT status FROM billing_checkouts WHERE id=?", String.class, checkout.id()))
                .isEqualTo("processing");
        assertThat(instant("SELECT updated_at FROM billing_checkouts WHERE id=?", checkout.id()))
                .isEqualTo(now.plus(1, ChronoUnit.MICROS));
        assertThat(jdbc.queryForObject("SELECT status FROM billing_checkouts WHERE id=?", String.class, expired.id()))
                .isEqualTo("open");

        billing.finishCheckout(checkout.id(), "failed", "INVALID_CARD", now.plusSeconds(5));
        billing.finishCheckout(checkout.id(), "failed", "INVALID_CARD", now.plusSeconds(5));
        assertThat(jdbc.queryForMap("SELECT status, result_code FROM billing_checkouts WHERE id=?", checkout.id()))
                .containsEntry("status", "failed").containsEntry("result_code", "INVALID_CARD");
        assertThat(instant("SELECT updated_at FROM billing_checkouts WHERE id=?", checkout.id())).isEqualTo(now.plusSeconds(5));
    }

    @Test
    @DisplayName("같은 창을 두 요청이 함께 집으면 뒤의 UPDATE 가 앞의 커밋을 기다렸다가 비어 있다. 앞의 것이 되돌리면 뒤의 것이 집는다")
    void twoClaimsOfTheSameCheckout() throws Exception {
        UUID user = member();
        Checkout committed = checkout(user, "state-race", now.plusSeconds(600));
        billing.openCheckout(committed);
        Race<Optional<Checkout>> first = holdOpen(() -> billing.claimCheckout("state-race", now));
        try {
            Future<Optional<Checkout>> later = first.pool.submit(() -> billing.claimCheckout("state-race", now));
            assertThat(awaitStatementWaitingOn("billing_checkouts")).startsWith("update billing_checkouts");
            first.commit();
            assertThat(first.result()).contains(committed);
            assertThat(later.get(20, TimeUnit.SECONDS)).isEmpty();
        } finally {
            first.pool.shutdownNow();
        }

        Checkout undone = checkout(user, "state-undo", now.plusSeconds(600));
        billing.openCheckout(undone);
        Race<Optional<Checkout>> rolledBack = holdOpen(() -> billing.claimCheckout("state-undo", now));
        try {
            Future<Optional<Checkout>> later = rolledBack.pool.submit(() -> billing.claimCheckout("state-undo", now));
            awaitStatementWaitingOn("billing_checkouts");
            rolledBack.rollback();
            assertThat(later.get(20, TimeUnit.SECONDS)).contains(undone);
        } finally {
            rolledBack.pool.shutdownNow();
        }
    }

    // ---- 카드 저장과 요금제 ----

    @Test
    @DisplayName("saveCard 는 처음이면 expired·toss·월 금액으로 넣고, 다시 오면 같은 행의 카드·고객 키와 updated_at 만 바꾸며 스토어 칸을 비운다(상태·요금제·금액·created_at 은 둔다). 활성이 아닌 계정은 null 이고 쓰지 않는다")
    void saveCardInsertsThenRebindsTheSameRow() {
        UUID user = member();
        UUID id = billing.saveCard(user, "ck-1", "k1:first", "신한", "1111-****", now.plusNanos(1_500));

        Map<String, Object> first = jdbc.queryForMap("SELECT * FROM billing_subscriptions WHERE user_id=?", user);
        assertThat(first).containsEntry("id", id).containsEntry("status", "expired").containsEntry("provider", "toss")
                .containsEntry("customer_key", "ck-1").containsEntry("billing_key", "k1:first")
                .containsEntry("card_company", "신한").containsEntry("card_number", "1111-****").containsEntry("amount", 3900)
                .containsEntry("plan", "monthly").containsEntry("retry_count", 0);
        assertThat(instant("SELECT created_at FROM billing_subscriptions WHERE id=?", id)).isEqualTo(now.plus(2, ChronoUnit.MICROS));
        assertThat(instant("SELECT updated_at FROM billing_subscriptions WHERE id=?", id)).isEqualTo(now.plus(2, ChronoUnit.MICROS));

        jdbc.update("""
                UPDATE billing_subscriptions SET status='active', provider='apple', plan='yearly', amount=32500,
                    store_product_id='pro_yearly', store_transaction_id='txn-1'
                WHERE id=?
                """, id);
        assertThat(billing.saveCard(user, "ck-2", "k1:second", "국민", "2222-****", now.plusSeconds(60))).isEqualTo(id);
        assertThat(billing.saveCard(user, "ck-2", "k1:second", "국민", "2222-****", now.plusSeconds(60)))
                .as("같은 요청이 두 번 와도 같은 행").isEqualTo(id);

        assertThat(jdbc.queryForMap("SELECT * FROM billing_subscriptions WHERE user_id=?", user))
                .containsEntry("id", id).containsEntry("status", "active").containsEntry("provider", "toss")
                .containsEntry("plan", "yearly").containsEntry("amount", 32500)
                .containsEntry("store_product_id", null).containsEntry("store_transaction_id", null)
                .containsEntry("customer_key", "ck-2").containsEntry("billing_key", "k1:second")
                .containsEntry("card_company", "국민").containsEntry("card_number", "2222-****");
        assertThat(instant("SELECT created_at FROM billing_subscriptions WHERE id=?", id)).isEqualTo(now.plus(2, ChronoUnit.MICROS));
        assertThat(instant("SELECT updated_at FROM billing_subscriptions WHERE id=?", id)).isEqualTo(now.plusSeconds(60));

        UUID gone = member();
        jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", gone);
        assertThat(billing.saveCard(gone, "ck-3", "k1:x", "신한", "3", now)).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM billing_subscriptions WHERE user_id=?", Integer.class, gone)).isZero();
    }

    @Test
    @DisplayName("openFirstPayment 는 toss 의 expired 구독이고 결과 모르는 결제가 없을 때만 요금제·금액·updated_at 을 적고 첫 결제를 unknown 으로 넣는다. 이미 구독 중이면 SUBSCRIBED, 결과 모르는 결제가 있으면 PENDING, 계정이 활성이 아니면 WITHDRAWN 이고 아무것도 쓰지 않는다")
    void openFirstPaymentOnlyBeforePaying() {
        UUID user = member();
        UUID expired = subscription(user, "expired", "toss", null);
        UUID active = subscription(member(), "active", "toss", now);
        UUID store = subscription(member(), "expired", "apple", null);

        assertThat(billing.openFirstPayment(first(expired, user, "first-1"), BillingRules.Plan.YEARLY, now.plusSeconds(5)))
                .isEqualTo(FirstPaymentOpening.OPENED);
        assertThat(billing.openFirstPayment(first(expired, user, "first-2"), BillingRules.Plan.MONTHLY, now.plusSeconds(6)))
                .as("앞의 첫 결제의 결과를 아직 모른다").isEqualTo(FirstPaymentOpening.PENDING);
        assertThat(billing.openFirstPayment(first(active, user, "first-3"), BillingRules.Plan.YEARLY, now.plusSeconds(5)))
                .isEqualTo(FirstPaymentOpening.SUBSCRIBED);
        assertThat(billing.openFirstPayment(first(store, user, "first-4"), BillingRules.Plan.YEARLY, now.plusSeconds(5)))
                .isEqualTo(FirstPaymentOpening.SUBSCRIBED);
        UUID gone = member();
        UUID goneId = subscription(gone, "expired", "toss", null);
        jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", gone);
        assertThat(billing.openFirstPayment(first(goneId, gone, "first-5"), BillingRules.Plan.YEARLY, now.plusSeconds(5)))
                .as("탈퇴가 먼저 끝났다").isEqualTo(FirstPaymentOpening.WITHDRAWN);

        assertThat(planAndAmount(expired)).isEqualTo("yearly 32500");
        assertThat(planAndAmount(active)).isEqualTo("monthly 3900");
        assertThat(planAndAmount(store)).isEqualTo("monthly 3900");
        assertThat(planAndAmount(goneId)).isEqualTo("monthly 3900");
        assertThat(instant("SELECT updated_at FROM billing_subscriptions WHERE id=?", expired)).isEqualTo(now.plusSeconds(5));
        assertThat(instant("SELECT updated_at FROM billing_subscriptions WHERE id=?", active)).isEqualTo(now);
        assertThat(jdbc.queryForList("SELECT order_id || ' ' || kind || ' ' || status FROM billing_payments", String.class))
                .containsExactly("first-1 first unknown");
    }

    @Test
    @DisplayName("같은 사람의 첫 결제를 두 요청이 함께 열면 뒤의 것이 계정 행 잠금에서 앞의 커밋을 기다렸다가 PENDING 이다. 앞의 것이 되돌리면 뒤의 것이 연다")
    void twoFirstPaymentsOfTheSamePerson() throws Exception {
        UUID user = member();
        UUID id = subscription(user, "expired", "toss", null);
        Race<FirstPaymentOpening> first = holdOpen(() ->
                billing.openFirstPayment(first(id, user, "first-race-1"), BillingRules.Plan.MONTHLY, now));
        try {
            Future<FirstPaymentOpening> later = first.pool.submit(() ->
                    billing.openFirstPayment(first(id, user, "first-race-2"), BillingRules.Plan.YEARLY, now));
            assertThat(awaitStatementWaitingOn("users")).startsWith("select").contains("for update");
            first.commit();
            assertThat(first.result()).isEqualTo(FirstPaymentOpening.OPENED);
            assertThat(later.get(20, TimeUnit.SECONDS)).isEqualTo(FirstPaymentOpening.PENDING);
        } finally {
            first.pool.shutdownNow();
        }
        assertThat(planAndAmount(id)).as("뒤의 요청은 요금제도 바꾸지 않는다").isEqualTo("monthly 3900");

        UUID other = member();
        UUID undoneId = subscription(other, "expired", "toss", null);
        Race<FirstPaymentOpening> rolledBack = holdOpen(() ->
                billing.openFirstPayment(first(undoneId, other, "first-undo-1"), BillingRules.Plan.MONTHLY, now));
        try {
            Future<FirstPaymentOpening> later = rolledBack.pool.submit(() ->
                    billing.openFirstPayment(first(undoneId, other, "first-undo-2"), BillingRules.Plan.YEARLY, now));
            awaitStatementWaitingOn("users");
            rolledBack.rollback();
            assertThat(later.get(20, TimeUnit.SECONDS)).isEqualTo(FirstPaymentOpening.OPENED);
        } finally {
            rolledBack.pool.shutdownNow();
        }
        assertThat(jdbc.queryForList("SELECT order_id FROM billing_payments ORDER BY order_id", String.class))
                .containsExactly("first-race-1", "first-undo-2");
        assertThat(planAndAmount(undoneId)).isEqualTo("yearly 32500");
    }

    @Test
    @DisplayName("같은 사람의 첫 결제 열기가 구독 줄을 잡은 뒤 결제를 넣기 전에 다른 창의 카드 저장이 끼어도 교착 없이 둘 다 끝난다")
    void firstPaymentAndSaveCardOfTheSamePersonDoNotDeadlock() throws Exception {
        UUID user = member();
        UUID id = subscription(user, "expired", "toss", null);

        assertThat(firstPaymentOverlappedBy(id, user, () -> billing.saveCard(user, "ck-" + id, "k2:new", "국민", "2", now)))
                .isEqualTo(id);

        assertThat(jdbc.queryForObject("SELECT order_id || ' ' || status FROM billing_payments", String.class))
                .isEqualTo("first-lock unknown");
        assertThat(jdbc.queryForObject("SELECT billing_key FROM billing_subscriptions WHERE id=?", String.class, id))
                .isEqualTo("k2:new");
    }

    @Test
    @DisplayName("같은 사람의 첫 결제 열기가 구독 줄을 잡은 뒤 결제를 넣기 전에 탈퇴가 끼어도 교착 없이 둘 다 끝나고, 탈퇴가 뒤에 구독을 끝낸다")
    void firstPaymentAndWithdrawalOfTheSamePersonDoNotDeadlock() throws Exception {
        UUID user = member();
        UUID id = subscription(user, "expired", "toss", null);

        firstPaymentOverlappedBy(id, user, () -> profiles.withdraw(user));

        assertThat(jdbc.queryForObject("SELECT order_id || ' ' || status FROM billing_payments", String.class))
                .isEqualTo("first-lock unknown");
        assertThat(jdbc.queryForObject("SELECT status || ' ' || coalesce(billing_key, '-') FROM billing_subscriptions WHERE id=?",
                String.class, id)).isEqualTo("expired -");
    }

    /**
     * 첫 결제 열기를 결제를 넣기 직전(구독 줄을 잡은 뒤)에 세우고, 같은 사람의 다른 요청이 잠금을 기다리기 시작하면 이어 간다. 둘 다
     * 20초 안에 끝나야 하고, 첫 결제는 열린다. 다른 요청의 결과를 돌려준다.
     */
    private <T> T firstPaymentOverlappedBy(UUID id, UUID user, Supplier<T> other) throws Exception {
        CountDownLatch paused = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<FirstPaymentOpening> opening = pool.submit(() -> {
                SqlRecorder.BEFORE.set(sql -> {
                    if (label(sql).equals("insert billing_payments on conflict")) {
                        paused.countDown();
                        await(resume);
                    }
                });
                try {
                    return billing.openFirstPayment(first(id, user, "first-lock"), BillingRules.Plan.MONTHLY, now);
                } finally {
                    SqlRecorder.BEFORE.remove();
                }
            });
            await(paused);
            Future<T> overlapping = pool.submit(other::get);
            awaitStatementWaitingOn("");
            resume.countDown();
            assertThat(opening.get(20, TimeUnit.SECONDS)).isEqualTo(FirstPaymentOpening.OPENED);
            return overlapping.get(20, TimeUnit.SECONDS);
        } finally {
            resume.countDown();
            pool.shutdownNow();
        }
    }

    // ---- 구독 상태 ----

    @Test
    @DisplayName("finishFirstPayment 는 결제를 done 으로 적고 같은 트랜잭션에서 expired 구독을 active·결제 기간으로 열며 해지·재시도를 비운다. 열었으면 SERVED(effect served), 두 번째는 ALREADY_DONE 이고 바꾸지 않는다. 활성이 아닌 계정, 이미 expired 가 아닌 구독, 그 사이 스토어 줄로 바뀐 구독은 결제만 done(effect pending)이고 UNSERVED 다")
    void finishFirstPaymentRecordsDoneAndOpens() {
        UUID user = member();
        UUID id = subscription(user, "expired", "toss", null);
        jdbc.update("UPDATE billing_subscriptions SET canceled_at=?, retry_count=2, next_retry_at=? WHERE id=?",
                at(now), at(now.plusSeconds(60)), id);
        Payment paid = first(id, user, "first-1");
        billing.openFirstPayment(paid, BillingRules.Plan.MONTHLY, now);

        assertThat(billing.finishFirstPayment(paid, "2026-11-25T12:00:00+09:00", now.plusSeconds(1)))
                .isEqualTo(PaidEffect.SERVED);
        assertThat(billing.finishFirstPayment(paid, "2026-11-25T12:00:00+09:00", now.plusSeconds(2)))
                .isEqualTo(PaidEffect.ALREADY_DONE);

        assertThat(state(id)).isEqualTo("active " + paid.periodStart() + " " + paid.periodEnd() + " - 0 -");
        assertThat(jdbc.queryForObject("SELECT status || ' ' || effect || ' ' || approved_at FROM billing_payments "
                + "WHERE order_id='first-1'", String.class)).isEqualTo("done served 2026-11-25T12:00:00+09:00");

        UUID gone = member();
        UUID goneId = subscription(gone, "expired", "toss", null);
        Payment orphan = first(goneId, gone, "first-gone");
        billing.openFirstPayment(orphan, BillingRules.Plan.MONTHLY, now);
        jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", gone);
        assertThat(billing.finishFirstPayment(orphan, null, now)).isEqualTo(PaidEffect.UNSERVED);
        assertThat(state(goneId)).startsWith("expired");

        UUID racer = member();
        UUID racerId = subscription(racer, "expired", "toss", null);
        Payment late = first(racerId, racer, "first-late");
        billing.openFirstPayment(late, BillingRules.Plan.MONTHLY, now);
        jdbc.update("UPDATE billing_subscriptions SET status='active', current_period_end=? WHERE id=?", at(now), racerId);
        assertThat(billing.finishFirstPayment(late, null, now)).isEqualTo(PaidEffect.UNSERVED);
        assertThat(state(racerId)).startsWith("active - " + now);

        UUID switched = member();
        UUID switchedId = subscription(switched, "expired", "toss", null);
        Payment stale = first(switchedId, switched, "first-store");
        billing.openFirstPayment(stale, BillingRules.Plan.MONTHLY, now);
        assertThat(billing.saveStore(switched, new StoreState(BillingRules.PROVIDER_APPLE, "pro_monthly", "txn-x",
                BillingRules.Status.EXPIRED, now.minusSeconds(60), now.minusSeconds(1), null), now,
                billing.issueStoreRead(switched).orElseThrow()))
                .as("승인을 기다리는 사이 스토어 웹훅이 expired 토스 줄을 스토어 줄로 바꾼다").isEqualTo(BillingRepository.StoreSave.SAVED);
        assertThat(billing.finishFirstPayment(stale, null, now)).as("스토어 줄은 토스 첫 결제로 열지 않는다").isEqualTo(PaidEffect.UNSERVED);
        assertThat(jdbc.queryForObject("SELECT provider || ' ' || status FROM billing_subscriptions WHERE id=?", String.class,
                switchedId)).isEqualTo("apple expired");
        assertThat(jdbc.queryForList("SELECT status || ' ' || effect FROM billing_payments "
                + "WHERE order_id IN ('first-gone','first-late','first-store')", String.class))
                .containsExactly("done pending", "done pending", "done pending");
    }

    @Test
    @DisplayName("finishRenewal 은 결제를 done 으로 적고 같은 트랜잭션에서 구독을 그 기간으로 넘긴다. 넘겼으면 SERVED(effect served), 두 번째는 ALREADY_DONE 이고 바꾸지 않는다. 그 사이 끝났거나 기간이 다른 구독은 결제만 done(effect pending)이고 UNSERVED 다")
    void finishRenewalRecordsDoneAndAdvances() {
        Instant end = now.plus(Duration.ofDays(30));
        for (String status : List.of("active", "canceled", "past_due")) {
            UUID user = member();
            UUID id = subscription(user, status, "toss", now);
            Payment paid = payment(id, user, "renew-" + status, "unknown", now, 1);
            billing.insertPayment(paid);

            assertThat(billing.finishRenewal(paid, "2026-11-25T12:00:00+09:00", now.plusSeconds(1))).isEqualTo(PaidEffect.SERVED);
            assertThat(billing.finishRenewal(paid, null, now.plusSeconds(2))).isEqualTo(PaidEffect.ALREADY_DONE);

            assertThat(state(id)).startsWith((status.equals("canceled") ? "canceled " : "active ") + now + " " + end);
            assertThat(payment("renew-" + status)).isEqualTo("done served 2026-11-25T12:00:00+09:00");
        }

        UUID gone = member();
        UUID goneId = subscription(gone, "expired", "toss", now);
        UUID moved = member();
        UUID movedId = subscription(moved, "active", "toss", now.plusSeconds(1));
        Payment ended = payment(goneId, gone, "renew-ended", "unknown", now, 1);
        Payment other = payment(movedId, moved, "renew-other", "unknown", now, 1);
        for (Payment paid : List.of(ended, other)) {
            billing.insertPayment(paid);
            assertThat(billing.finishRenewal(paid, "2026-11-25T12:00:00+09:00", now)).isEqualTo(PaidEffect.UNSERVED);
            assertThat(payment(paid.orderId())).isEqualTo("done pending 2026-11-25T12:00:00+09:00");
        }
        assertThat(state(goneId)).startsWith("expired - " + now);
        assertThat(state(movedId)).startsWith("active - " + now.plusSeconds(1));
    }

    @Test
    @DisplayName("자동결제 승인을 적는 사이 탈퇴가 구독 줄을 먼저 잡았으면, 그 커밋을 기다렸다가 기간을 넘기지 않고 UNSERVED 다")
    void finishRenewalAfterAConcurrentWithdrawal() throws Exception {
        UUID user = member();
        UUID id = subscription(user, "active", "toss", now);
        Payment paid = payment(id, user, "renew-race", "unknown", now, 1);
        billing.insertPayment(paid);
        Race<Boolean> withdrawal = holdOpen(() -> {
            profiles.withdraw(user);
            return true;
        });
        try {
            Future<PaidEffect> later = withdrawal.pool.submit(() -> billing.finishRenewal(paid, null, now));
            assertThat(awaitStatementWaitingOn("billing_subscriptions")).startsWith("update billing_subscriptions");
            withdrawal.commit();
            assertThat(later.get(20, TimeUnit.SECONDS)).isEqualTo(PaidEffect.UNSERVED);
        } finally {
            withdrawal.pool.shutdownNow();
        }
        assertThat(state(id)).startsWith("expired - " + now);
    }

    @Test
    @DisplayName("advance 는 기간 끝이 넘긴 시작과 같은 active·canceled·past_due 만 다음 기간으로 넘긴다. canceled 는 canceled 로 남는다. 같은 시작으로 두 번 오면 두 번째는 바꾸지 않는다")
    void advanceMovesOnlyTheMatchingPeriodOnce() {
        Instant start = now;
        Instant end = now.plus(Duration.ofDays(30));
        UUID active = subscription(member(), "active", "toss", start);
        UUID canceled = subscription(member(), "canceled", "toss", start);
        UUID pastDue = subscription(member(), "past_due", "toss", start);
        UUID expired = subscription(member(), "expired", "toss", start);
        UUID otherPeriod = subscription(member(), "active", "toss", start.plusSeconds(1));
        jdbc.update("UPDATE billing_subscriptions SET retry_count=2, next_retry_at=? WHERE id=?", at(now), pastDue);

        for (UUID id : List.of(active, canceled, pastDue, expired, otherPeriod)) {
            billing.advance(id, start, end, now.plusSeconds(1));
        }
        billing.advance(active, start, end.plus(Duration.ofDays(30)), now.plusSeconds(2));

        assertThat(state(active)).isEqualTo("active " + start + " " + end + " - 0 -");
        assertThat(state(canceled)).startsWith("canceled " + start + " " + end);
        assertThat(state(pastDue)).isEqualTo("active " + start + " " + end + " - 0 -");
        assertThat(state(expired)).startsWith("expired - " + start);
        assertThat(state(otherPeriod)).startsWith("active - " + start.plusSeconds(1));
    }

    @Test
    @DisplayName("markPastDue 는 읽어 둔 상태·기간 끝·재시도 횟수가 그대로인 active·past_due 만 past_due 로 바꾸고 재시도 칸을 적는다. expire 도 읽어 둔 그대로일 때만 expired 로 바꾸고 카드 키·재시도 시각을 비운다. 낡은 읽기는 false 이고 바꾸지 않는다. dropUnpaidKey 는 expired 이고 키가 있을 때만 키를 비운다")
    void pastDueExpireAndDropKey() {
        UUID active = subscription(member(), "active", "toss", now);
        UUID canceled = subscription(member(), "canceled", "toss", now);
        Subscription first = read(active);
        assertThat(billing.markPastDue(first, 1, now.plusSeconds(3600), now.plusSeconds(1))).isTrue();
        assertThat(billing.markPastDue(first, 2, now.plusSeconds(7200), now.plusSeconds(2))).as("낡은 읽기").isFalse();
        Subscription second = read(active);
        assertThat(billing.markPastDue(second, 2, now.plusSeconds(7200), now.plusSeconds(2))).isTrue();
        assertThat(billing.markPastDue(read(canceled), 1, now.plusSeconds(3600), now.plusSeconds(1))).isFalse();
        assertThat(state(active)).isEqualTo("past_due - " + now + " - 2 " + now.plusSeconds(7200));
        assertThat(state(canceled)).startsWith("canceled");

        assertThat(billing.expire(second, now.plusSeconds(3))).as("재시도 횟수가 바뀐 낡은 읽기").isFalse();
        Subscription last = read(active);
        assertThat(billing.expire(last, now.plusSeconds(3))).isTrue();
        assertThat(billing.expire(last, now.plusSeconds(4))).as("이미 끝났다").isFalse();
        assertThat(state(active)).isEqualTo("expired - " + now + " - 2 -");
        assertThat(jdbc.queryForObject("SELECT billing_key FROM billing_subscriptions WHERE id=?", String.class, active)).isNull();
        assertThat(instant("SELECT updated_at FROM billing_subscriptions WHERE id=?", active)).isEqualTo(now.plusSeconds(3));

        Instant next = now.plus(Duration.ofDays(30));
        UUID paid = subscription(member(), "past_due", "toss", now);
        Subscription beforePaying = read(paid);
        billing.advance(paid, now, next, now.plusSeconds(1));
        assertThat(billing.markPastDue(beforePaying, 1, now.plusSeconds(3600), now.plusSeconds(2)))
                .as("읽은 뒤 결제돼 기간이 넘어갔다").isFalse();
        assertThat(billing.expire(beforePaying, now.plusSeconds(2))).as("읽은 뒤 결제돼 기간이 넘어갔다").isFalse();
        assertThat(state(paid)).isEqualTo("active " + now + " " + next + " - 0 -");

        UUID noPeriod = subscription(member(), "canceled", "toss", null);
        assertThat(billing.expire(read(noPeriod), now.plusSeconds(1))).as("기간이 없는 줄은 기간 없음 그대로일 때").isTrue();
        assertThat(state(noPeriod)).startsWith("expired - -");

        UUID unpaid = subscription(member(), "expired", "toss", null);
        UUID paying = subscription(member(), "active", "toss", now);
        billing.dropUnpaidKey(unpaid, now.plusSeconds(5));
        billing.dropUnpaidKey(unpaid, now.plusSeconds(6));
        billing.dropUnpaidKey(paying, now.plusSeconds(5));
        assertThat(jdbc.queryForObject("SELECT billing_key FROM billing_subscriptions WHERE id=?", String.class, unpaid)).isNull();
        assertThat(instant("SELECT updated_at FROM billing_subscriptions WHERE id=?", unpaid))
                .as("키가 없으면 두 번째는 바꾸지 않는다").isEqualTo(now.plusSeconds(5));
        assertThat(jdbc.queryForObject("SELECT billing_key FROM billing_subscriptions WHERE id=?", String.class, paying))
                .isEqualTo("k1:key");
    }

    @Test
    @DisplayName("cancel 은 active 일 때만 canceled 로 바꾸고 true 다. 두 번째·active 가 아닌 구독은 false 이고 바꾸지 않는다. release 는 lease 를 비운다")
    void cancelOnlyOnceAndRelease() {
        UUID id = subscription(member(), "active", "toss", now);
        UUID pastDue = subscription(member(), "past_due", "toss", now);

        assertThat(billing.cancel(id, now.plusNanos(1_500))).isTrue();
        assertThat(billing.cancel(id, now.plusSeconds(9))).isFalse();
        assertThat(billing.cancel(pastDue, now)).isFalse();
        assertThat(billing.cancel(UUID.randomUUID(), now)).isFalse();
        assertThat(state(id)).isEqualTo("canceled - " + now + " " + now.plus(2, ChronoUnit.MICROS) + " 0 -");
        assertThat(state(pastDue)).startsWith("past_due");

        jdbc.update("UPDATE billing_subscriptions SET lease_until=? WHERE id=?", at(now), id);
        billing.release(id);
        billing.release(id);
        assertThat(jdbc.queryForObject("SELECT lease_until FROM billing_subscriptions WHERE id=?", OffsetDateTime.class, id)).isNull();
    }

    @Test
    @DisplayName("claim 은 점유가 비었거나 지난 구독 하나만 점유하고 true 다. 점유 중이면 false 이고 claimDue 도 그 구독을 집지 않는다")
    void claimOneSubscription() {
        Duration lease = Duration.ofMinutes(5);
        UUID id = subscription(member(), "active", "toss", now.minusSeconds(60));

        assertThat(billing.claim(id, now, lease)).isTrue();
        assertThat(billing.claim(id, now.plusSeconds(60), lease)).isFalse();
        assertThat(billing.claimDue(now.plusSeconds(60), lease)).isEmpty();
        assertThat(billing.claim(id, now.plus(Duration.ofMinutes(6)), lease)).as("지난 점유").isTrue();
        assertThat(instant("SELECT lease_until FROM billing_subscriptions WHERE id=?", id))
                .isEqualTo(now.plus(Duration.ofMinutes(11)));
        assertThat(billing.claim(UUID.randomUUID(), now, lease)).isFalse();

        billing.release(id);
        assertThat(billing.claimDue(now, lease)).contains(id);
        assertThat(billing.claim(id, now, lease)).as("claimDue 의 점유").isFalse();
    }

    @Test
    @DisplayName("같은 구독을 두 요청이 함께 해지하면 뒤의 것이 앞의 커밋을 기다렸다가 false 다. 앞의 것이 되돌리면 뒤의 것이 해지한다")
    void twoCancelsOfTheSameSubscription() throws Exception {
        UUID id = subscription(member(), "active", "toss", now);
        Race<Boolean> first = holdOpen(() -> billing.cancel(id, now));
        try {
            Future<Boolean> later = first.pool.submit(() -> billing.cancel(id, now.plusSeconds(1)));
            assertThat(awaitStatementWaitingOn("billing_subscriptions")).startsWith("update billing_subscriptions");
            first.commit();
            assertThat(first.result()).isTrue();
            assertThat(later.get(20, TimeUnit.SECONDS)).isFalse();
        } finally {
            first.pool.shutdownNow();
        }

        UUID undone = subscription(member(), "active", "toss", now);
        Race<Boolean> rolledBack = holdOpen(() -> billing.cancel(undone, now));
        try {
            Future<Boolean> later = rolledBack.pool.submit(() -> billing.cancel(undone, now.plusSeconds(1)));
            awaitStatementWaitingOn("billing_subscriptions");
            rolledBack.rollback();
            assertThat(later.get(20, TimeUnit.SECONDS)).isTrue();
        } finally {
            rolledBack.pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("갱신 결제 중에 해지가 먼저 커밋되면 advance 는 그 뒤에서 기다렸다가 기간을 넘기되 canceled 를 남긴다")
    void advanceAfterAConcurrentCancelKeepsTheCancel() throws Exception {
        UUID id = subscription(member(), "active", "toss", now);
        Instant end = now.plus(Duration.ofDays(30));
        Race<Boolean> cancel = holdOpen(() -> billing.cancel(id, now));
        try {
            Future<?> advance = cancel.pool.submit(() -> billing.advance(id, now, end, now.plusSeconds(1)));
            awaitStatementWaitingOn("billing_subscriptions");
            cancel.commit();
            advance.get(20, TimeUnit.SECONDS);
        } finally {
            cancel.pool.shutdownNow();
        }
        assertThat(state(id)).startsWith("canceled " + now + " " + end);
    }

    // ---- 결제 기록 ----

    @Test
    @DisplayName("insertPayment 는 모든 칸을 적고 true 다. 같은 주문 번호가 다시 오면 false 이고 있던 행을 건드리지 않는다")
    void insertPaymentIsOncePerOrder() {
        UUID user = member();
        UUID subscription = subscription(user, "active", "toss", now);
        Payment payment = payment(subscription, user, "order-1", "unknown", now, 1);

        assertThat(billing.insertPayment(payment)).isTrue();
        assertThat(billing.insertPayment(new Payment(UUID.randomUUID(), subscription, user, "order-1", "first", 1,
                "done", now, now, 9))).isFalse();

        assertThat(billing.findPayment("order-1")).contains(payment);
        assertThat(jdbc.queryForMap("SELECT check_count, approved_at, failure_code FROM billing_payments WHERE order_id='order-1'"))
                .containsEntry("check_count", 0).containsEntry("approved_at", null).containsEntry("failure_code", null);
        assertThat(billing.findPayment("order-none")).isEmpty();
    }

    @Test
    @DisplayName("같은 주문 번호를 두 요청이 함께 넣으면 뒤의 INSERT 가 앞의 커밋을 기다렸다가 false 다. 앞의 것이 되돌리면 뒤의 것이 넣는다")
    void twoInsertsOfTheSameOrder() throws Exception {
        UUID user = member();
        UUID subscription = subscription(user, "active", "toss", now);
        Race<Boolean> first = holdOpen(() -> billing.insertPayment(payment(subscription, user, "order-race", "unknown", now, 1)));
        try {
            Future<Boolean> later = first.pool.submit(() ->
                    billing.insertPayment(payment(subscription, user, "order-race", "unknown", now, 2)));
            assertThat(awaitStatementWaitingOn("billing_payments")).startsWith("insert into billing_payments");
            first.commit();
            assertThat(first.result()).isTrue();
            assertThat(later.get(20, TimeUnit.SECONDS)).isFalse();
        } finally {
            first.pool.shutdownNow();
        }

        Race<Boolean> rolledBack = holdOpen(() -> billing.insertPayment(payment(subscription, user, "order-undo", "unknown", now, 1)));
        try {
            Future<Boolean> later = rolledBack.pool.submit(() ->
                    billing.insertPayment(payment(subscription, user, "order-undo", "unknown", now, 2)));
            awaitStatementWaitingOn("billing_payments");
            rolledBack.rollback();
            assertThat(later.get(20, TimeUnit.SECONDS)).isTrue();
        } finally {
            rolledBack.pool.shutdownNow();
        }
        assertThat(jdbc.queryForList("SELECT order_id || ' ' || attempt FROM billing_payments ORDER BY order_id", String.class))
                .containsExactly("order-race 1", "order-undo 2");
    }

    @Test
    @DisplayName("hasUnresolvedPayment 는 done·failed 가 아닌 자기 결제가 있는가다. lastPayment 는 같은 기간 시작의 가장 큰 시도다")
    void unresolvedAndLastPayment() {
        UUID user = member();
        UUID subscription = subscription(user, "active", "toss", now);
        UUID other = member();
        UUID otherSubscription = subscription(other, "active", "toss", now);
        billing.insertPayment(payment(subscription, user, "o-1", "failed", now, 1));
        billing.insertPayment(payment(subscription, user, "o-2", "done", now, 3));
        billing.insertPayment(payment(subscription, user, "o-3", "failed", now, 2));
        billing.insertPayment(payment(subscription, user, "o-4", "failed", now.plusSeconds(1), 9));
        billing.insertPayment(payment(otherSubscription, other, "o-5", "unknown", now, 1));

        assertThat(billing.hasUnresolvedPayment(user)).isFalse();
        assertThat(billing.hasUnresolvedPayment(other)).isTrue();
        assertThat(billing.lastPayment(subscription, now)).map(Payment::orderId).contains("o-2");
        assertThat(billing.lastPayment(subscription, now.minusSeconds(1))).isEmpty();
    }

    @Test
    @DisplayName("finishPayment 는 done 이 아닌 결제만 상태·승인 시각·실패 코드·updated_at 을 바꾼다. done 뒤에 다시 와도 바꾸지 않는다")
    void finishPaymentNeverOverwritesDone() {
        UUID user = member();
        UUID subscription = subscription(user, "active", "toss", now);
        billing.insertPayment(payment(subscription, user, "order-f", "unknown", now, 1));

        billing.finishPayment("order-f", "failed", null, "REJECT", now.plusSeconds(1));
        billing.finishPayment("order-f", "done", "2026-11-25T12:00:01+09:00", null, now.plusSeconds(2));
        billing.finishPayment("order-f", "failed", null, "LATE", now.plusSeconds(3));

        assertThat(jdbc.queryForMap("SELECT status, approved_at, failure_code FROM billing_payments WHERE order_id='order-f'"))
                .containsEntry("status", "done").containsEntry("approved_at", "2026-11-25T12:00:01+09:00")
                .containsEntry("failure_code", null);
        assertThat(instant("SELECT updated_at FROM billing_payments WHERE order_id=?", "order-f")).isEqualTo(now.plusSeconds(2));
    }

    @Test
    @DisplayName("claimUnsettledPayment 는 구독 기간이 되지 못한(effect pending) 결제 중 조용한 하나를 집어 updated_at 을 미루고, "
            + "markRefundAlerted 는 그 결제만 한 번 refund 로 바꾼다. 구독 기간이 된 결제·실패·옛 결제(NULL)는 집지 않는다(SOMA-1284)")
    void unsettledPaymentIsClaimedAndMarkedOnce() {
        UUID user = member();
        UUID subscription = subscription(user, "active", "toss", now);
        Payment served = payment(subscription, user, "order-served", "unknown", now, 1);
        Payment unserved = payment(subscription, user, "order-unserved", "unknown", now, 2);
        billing.insertPayment(served);
        billing.insertPayment(unserved);
        billing.insertPayment(payment(subscription, user, "order-failed", "unknown", now, 3));
        billing.insertPayment(payment(subscription, user, "order-legacy", "done", now, 4));
        billing.finishRenewal(served, null, now);
        billing.finishRenewal(unserved, null, now);
        billing.finishPayment("order-failed", "failed", null, "REJECT", now);

        assertThat(effects()).containsExactly("order-served served", "order-unserved pending", "order-failed -", "order-legacy -");
        assertThat(billing.claimUnsettledPayment(now.plus(Duration.ofMinutes(9)), Duration.ofMinutes(10))).isEmpty();
        Instant later = now.plus(Duration.ofMinutes(11));
        assertThat(billing.claimUnsettledPayment(later, Duration.ofMinutes(10))).map(Payment::orderId).contains("order-unserved");
        assertThat(instant("SELECT updated_at FROM billing_payments WHERE order_id=?", "order-unserved")).isEqualTo(later);
        assertThat(billing.claimUnsettledPayment(later.plusSeconds(1), Duration.ofMinutes(10))).as("방금 집은 결제").isEmpty();

        for (String order : List.of("order-unserved", "order-unserved", "order-served", "order-failed", "order-legacy")) {
            later = later.plusSeconds(1);
            billing.markRefundAlerted(order, later);
        }

        assertThat(effects()).containsExactly("order-served served", "order-unserved refund", "order-failed -", "order-legacy -");
        assertThat(instant("SELECT updated_at FROM billing_payments WHERE order_id=?", "order-unserved"))
                .as("두 번째는 바꾸지 않는다").isEqualTo(now.plus(Duration.ofMinutes(11)).plusSeconds(1));
        assertThat(billing.claimUnsettledPayment(later.plus(Duration.ofHours(1)), Duration.ofMinutes(10))).isEmpty();
    }

    @Test
    @DisplayName("advance 는 기간을 넘겼으면 true, 조건이 맞지 않아 0행이면 false 다")
    void advanceReportsWhetherItMoved() {
        UUID id = subscription(member(), "active", "toss", now);
        assertThat(billing.advance(id, now, now.plusSeconds(60), now)).isTrue();
        assertThat(billing.advance(id, now, now.plusSeconds(60), now)).isFalse();
        UUID expired = subscription(member(), "expired", "toss", now);
        assertThat(billing.advance(expired, now, now.plusSeconds(60), now)).isFalse();
    }

    // ---- 스토어 ----

    @Test
    @DisplayName("expireStore 는 apple·google 의 expired 아닌 구독만 expired 로 바꾸고 해지 시각을 비우며 true 다. 두 번째·toss·없는 회원은 false 다")
    void expireStoreOnlyOnceAndOnlyForStores() {
        UUID apple = member();
        UUID appleId = subscription(apple, "canceled", "apple", now);
        jdbc.update("UPDATE billing_subscriptions SET canceled_at=? WHERE id=?", at(now), appleId);
        UUID toss = member();
        subscription(toss, "active", "toss", now);

        assertThat(billing.expireStore(apple, now.plusSeconds(1), ticket(apple))).isTrue();
        assertThat(billing.expireStore(apple, now.plusSeconds(2), ticket(apple))).isFalse();
        assertThat(billing.expireStore(toss, now, ticket(toss))).isFalse();
        UUID none = member();
        assertThat(billing.expireStore(none, now, ticket(none))).isFalse();
        assertThat(state(appleId)).isEqualTo("expired - " + now + " - 0 -");
        assertThat(instant("SELECT updated_at FROM billing_subscriptions WHERE id=?", appleId)).isEqualTo(now.plusSeconds(1));
        assertThat(reads(none)).as("줄이 없어도 순번은 적는다").isEqualTo("1 1");
    }

    @Test
    @DisplayName("스토어 조회 순번: 활성 계정에만 1부터 매기고, 탈퇴·없는 회원은 비어 있으며 표에 행을 넣지 않는다")
    void issueStoreReadNumbersActiveAccountsOnly() {
        UUID user = member();
        UUID gone = member();
        profiles.withdraw(gone);

        assertThat(billing.issueStoreRead(user)).hasValue(1);
        assertThat(billing.issueStoreRead(user)).hasValue(2);
        assertThat(billing.issueStoreRead(gone)).isEmpty();
        assertThat(billing.issueStoreRead(UUID.randomUUID())).isEmpty();
        assertThat(reads(user)).isEqualTo("2 0");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM billing_store_reads", Integer.class)).isOne();
    }

    @Test
    @DisplayName("스토어 조회 순번: 뒤에 시작한 조회의 결과(갱신·없음·끝남)를 반영한 뒤 온 앞 조회의 결과는 쓰지 않는다(STALE·false). "
            + "같은 시각이어도 순번으로 가른다. 결과를 적지 않은 순번(실패한 조회)은 앞 순번을 막지 않는다")
    void staleStoreResultsAreDiscarded() {
        UUID user = member();
        long older = ticket(user);
        long newer = ticket(user);
        StoreState renewed = store(BillingRules.Status.ACTIVE, now.plus(Duration.ofDays(60)));
        StoreState old = store(BillingRules.Status.ACTIVE, now.plus(Duration.ofDays(30)));

        assertThat(billing.saveStore(user, renewed, now, newer)).isEqualTo(BillingRepository.StoreSave.SAVED);
        assertThat(billing.saveStore(user, old, now, older)).isEqualTo(BillingRepository.StoreSave.STALE);
        assertThat(billing.saveStore(user, old, now, newer)).as("같은 순번은 한 번만 쓴다").isEqualTo(BillingRepository.StoreSave.STALE);
        assertThat(billing.find(user).orElseThrow().periodEnd()).isEqualTo(now.plus(Duration.ofDays(60)));
        assertThat(reads(user)).isEqualTo("2 2");

        long failed = ticket(user);
        long latest = ticket(user);
        assertThat(failed).isLessThan(latest);
        assertThat(billing.saveStore(user, store(BillingRules.Status.CANCELED, now.plus(Duration.ofDays(60))), now, failed))
                .as("뒤 순번(%d)이 아직 적히지 않았으면 앞 순번의 결과를 쓴다", latest).isEqualTo(BillingRepository.StoreSave.SAVED);
        assertThat(billing.expireStore(user, now, latest)).as("최신 결과의 끝남은 그대로 쓴다").isTrue();
        assertThat(billing.saveStore(user, renewed, now, failed)).isEqualTo(BillingRepository.StoreSave.STALE);
        assertThat(billing.find(user).orElseThrow().status()).isEqualTo(BillingRules.Status.EXPIRED);

        UUID fresh = member();
        long freshOlder = ticket(fresh);
        long freshNewer = ticket(fresh);
        assertThat(billing.expireStore(fresh, now, freshNewer)).as("구독 없음").isFalse();
        assertThat(billing.saveStore(fresh, old, now, freshOlder)).as("아직 줄 없음도 지킨다").isEqualTo(BillingRepository.StoreSave.STALE);
        assertThat(billing.find(fresh)).isEmpty();

        UUID ended = member();
        assertThat(billing.saveStore(ended, store(BillingRules.Status.EXPIRED, now.minusSeconds(1)), now, ticket(ended)))
                .as("끝난 옛 구매만으로 줄을 만들지 않는다").isEqualTo(BillingRepository.StoreSave.BLOCKED);
        assertThat(billing.find(ended)).isEmpty();
        assertThat(reads(ended)).isEqualTo("1 1");
    }

    @Test
    @DisplayName("스토어 응답을 기다리던 중 탈퇴가 먼저 계정을 잠그면, 탈퇴가 끝난 뒤 구독을 다시 열지 않는다")
    void anInFlightStoreReadCannotReopenAWithdrawnAccount() throws Exception {
        UUID user = member();
        subscription(user, "active", "apple", now.plus(Duration.ofDays(1)));
        long issued = ticket(user);
        Race<Integer> closing = holdOpen(() -> {
            jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", user);
            return jdbc.update("UPDATE billing_subscriptions SET status='expired' WHERE user_id=?", user);
        });
        try {
            Future<BillingRepository.StoreSave> late = closing.pool.submit(() ->
                    billing.saveStore(user, store(BillingRules.Status.ACTIVE, now.plus(Duration.ofDays(31))), now, issued));
            assertThat(awaitStatementWaitingOn("users")).startsWith("select").contains("for update");
            closing.commit();
            assertThat(closing.result()).isOne();
            assertThat(late.get(20, TimeUnit.SECONDS)).isEqualTo(BillingRepository.StoreSave.BLOCKED);
        } finally {
            closing.pool.shutdownNow();
        }
        assertThat(billing.find(user).orElseThrow().status()).isEqualTo(BillingRules.Status.EXPIRED);
        assertThat(reads(user)).as("탈퇴한 계정에 응답을 반영하지 않는다").isEqualTo("1 0");
    }

    @Test
    @DisplayName("스토어 조회 순번: 한 사람의 결과 쓰기는 계정 행 잠금으로 줄 선다. 앞 순번의 쓰기가 커밋하기 전 뒤 순번은 기다렸다가 "
            + "그 결과 위에 쓰고, 앞 순번이 뒤에 오면 쓴 것 없이 끝난다")
    void storeResultWritesQueueOnTheAccountRow() throws Exception {
        UUID user = member();
        long older = ticket(user);
        long newer = ticket(user);
        Race<BillingRepository.StoreSave> first = holdOpen(() ->
                billing.saveStore(user, store(BillingRules.Status.ACTIVE, now.plus(Duration.ofDays(30))), now, older));
        try {
            Future<Boolean> later = first.pool.submit(() -> billing.expireStore(user, now, newer));
            assertThat(awaitStatementWaitingOn("users")).startsWith("select").contains("for update");
            first.commit();
            assertThat(first.result()).isEqualTo(BillingRepository.StoreSave.SAVED);
            assertThat(later.get(20, TimeUnit.SECONDS)).as("앞 순번이 만든 줄을 최신 결과(없음)가 끝낸다").isTrue();
        } finally {
            first.pool.shutdownNow();
        }
        assertThat(billing.find(user).orElseThrow().status()).isEqualTo(BillingRules.Status.EXPIRED);
        assertThat(reads(user)).isEqualTo("2 2");

        UUID other = member();
        long otherOlder = ticket(other);
        long otherNewer = ticket(other);
        Race<BillingRepository.StoreSave> newerFirst = holdOpen(() ->
                billing.saveStore(other, store(BillingRules.Status.ACTIVE, now.plus(Duration.ofDays(60))), now, otherNewer));
        try {
            Future<BillingRepository.StoreSave> late = newerFirst.pool.submit(() ->
                    billing.saveStore(other, store(BillingRules.Status.ACTIVE, now.plus(Duration.ofDays(30))), now, otherOlder));
            awaitStatementWaitingOn("users");
            newerFirst.commit();
            assertThat(newerFirst.result()).isEqualTo(BillingRepository.StoreSave.SAVED);
            assertThat(late.get(20, TimeUnit.SECONDS)).isEqualTo(BillingRepository.StoreSave.STALE);
        } finally {
            newerFirst.pool.shutdownNow();
        }
        assertThat(billing.find(other).orElseThrow().periodEnd()).isEqualTo(now.plus(Duration.ofDays(60)));
    }

    // ---- 문장 ----

    @Test
    @DisplayName("포트 메서드마다 나가는 문장의 수와 종류")
    void eachPortMethodSendsTheseStatements() {
        SoftAssertions soft = new SoftAssertions();
        UUID user = member();
        UUID id = billing.saveCard(user, "ck-s", "k1:s", "신한", "1", now);
        soft.assertThat(statementsOf(() -> billing.saveCard(user, "ck-s", "k1:s", "신한", "1", now)))
                .as("upsert 는 한 문장이고 RETURNING 대신 회원의 한 행을 다시 읽는다")
                .containsExactly("select users for update of ue1_0", "insert billing_subscriptions on conflict",
                        "select billing_subscriptions");
        soft.assertThat(statementsOf(() -> billing.find(user))).containsExactly("select billing_subscriptions");
        soft.assertThat(statementsOf(() -> billing.findById(id))).containsExactly("select billing_subscriptions");
        soft.assertThat(statementsOf(() -> billing.displayName(user))).containsExactly("select users");
        soft.assertThat(statementsOf(() -> billing.email(user))).containsExactly("select users");
        soft.assertThat(statementsOf(() -> billing.signedUpAt(user))).containsExactly("select users");
        soft.assertThat(statementsOf(() -> billing.termsV2PublishedAt())).containsExactly("select consent_documents");
        soft.assertThat(statementsOf(() -> billing.grantEnd(user, now))).containsExactly("select billing_pro_grants");
        Checkout checkout = checkout(user, "state-s", now.plusSeconds(600));
        soft.assertThat(statementsOf(() -> {
            billing.openCheckout(checkout);
            return null;
        })).containsExactly("insert billing_checkouts");
        soft.assertThat(statementsOf(() -> billing.findOpenCheckout("state-s", now))).containsExactly("select billing_checkouts");
        soft.assertThat(statementsOf(() -> billing.claimCheckout("state-s", now)))
                .as("조건부 갱신은 한 문장이고 집었으면 RETURNING 대신 다시 읽는다")
                .containsExactly("update billing_checkouts", "select billing_checkouts");
        soft.assertThat(statementsOf(() -> billing.claimCheckout("state-s", now)))
                .as("집을 창이 없으면 다시 읽지 않는다").containsExactly("update billing_checkouts");
        soft.assertThat(statementsOf(() -> {
            billing.finishCheckout(checkout.id(), "done", null, now);
            return null;
        })).containsExactly("update billing_checkouts");
        Payment opened = first(id, user, "first-s");
        soft.assertThat(statementsOf(() -> billing.openFirstPayment(opened, BillingRules.Plan.YEARLY, now)))
                .as("카드 저장·탈퇴와 같은 순서로 계정 행과 구독 줄을 잠그고 조건을 본 뒤 요금제를 적고 결제를 넣는다")
                .containsExactly("select users for update of ue1_0", "select billing_subscriptions for update of bse1_0",
                        "select billing_payments",
                        "update billing_subscriptions", "insert billing_payments on conflict");
        soft.assertThat(statementsOf(() -> billing.finishFirstPayment(opened, null, now)))
                .containsExactly("select users for update of ue1_0", "update billing_payments", "update billing_subscriptions",
                        "update billing_payments");
        Payment renewal = payment(id, user, "renew-s", "unknown", opened.periodEnd(), 1);
        billing.insertPayment(renewal);
        soft.assertThat(statementsOf(() -> billing.finishRenewal(renewal, null, now)))
                .containsExactly("update billing_payments", "update billing_subscriptions", "update billing_payments");
        soft.assertThat(statementsOf(() -> {
            billing.advance(id, now.plusSeconds(60), now.plusSeconds(120), now);
            return null;
        })).containsExactly("update billing_subscriptions");
        Subscription read = billing.findById(id).orElseThrow();
        soft.assertThat(statementsOf(() -> billing.markPastDue(read, 1, now, now))).containsExactly("update billing_subscriptions");
        soft.assertThat(statementsOf(() -> billing.cancel(id, now))).containsExactly("update billing_subscriptions");
        soft.assertThat(statementsOf(() -> billing.expire(read, now))).containsExactly("update billing_subscriptions");
        soft.assertThat(statementsOf(() -> billing.claim(id, now, Duration.ofMinutes(5))))
                .containsExactly("update billing_subscriptions");
        soft.assertThat(statementsOf(() -> {
            billing.dropUnpaidKey(id, now);
            return null;
        })).containsExactly("update billing_subscriptions");
        soft.assertThat(statementsOf(() -> billing.claimDue(now, Duration.ofMinutes(5))))
                .containsExactly("update billing_subscriptions for update of s skip locked returning");
        soft.assertThat(statementsOf(() -> {
            billing.release(id);
            return null;
        })).containsExactly("update billing_subscriptions");
        soft.assertThat(statementsOf(() -> billing.insertPayment(payment(id, user, "order-s", "unknown", now, 1))))
                .containsExactly("insert billing_payments on conflict");
        soft.assertThat(statementsOf(() -> billing.findPayment("order-s"))).containsExactly("select billing_payments");
        soft.assertThat(statementsOf(() -> billing.hasUnresolvedPayment(user))).containsExactly("select billing_payments");
        soft.assertThat(statementsOf(() -> billing.lastPayment(id, now))).containsExactly("select billing_payments");
        soft.assertThat(statementsOf(() -> {
            billing.finishPayment("order-s", "done", null, null, now);
            return null;
        })).containsExactly("update billing_payments");
        soft.assertThat(statementsOf(() -> billing.claimUnknownPayment(now, Duration.ofMinutes(5), 3)))
                .containsExactly("update billing_payments for update skip locked returning");
        soft.assertThat(statementsOf(() -> {
            billing.markRefundAlerted("order-s", now);
            return null;
        })).containsExactly("update billing_payments");
        soft.assertThat(statementsOf(() -> billing.claimUnsettledPayment(now, Duration.ofMinutes(5))))
                .containsExactly("update billing_payments for update skip locked returning");
        UUID storeUser = member();
        soft.assertThat(statementsOf(() -> billing.issueStoreRead(storeUser)))
                .containsExactly("insert billing_store_reads on conflict returning");
        soft.assertThat(statementsOf(() -> billing.settleStoreRead(storeUser, 1)))
                .containsExactly("select users for update of ue1_0", "update billing_store_reads");
        long storeTicket = ticket(storeUser);
        soft.assertThat(statementsOf(() -> billing.saveStore(storeUser, new StoreState(BillingRules.PROVIDER_APPLE,
                "pro_monthly", "txn-s", BillingRules.Status.ACTIVE, now, now.plusSeconds(60), null), now, storeTicket)))
                .as("탈퇴와 같은 계정 행을 잠그고 순번을 적은 뒤 쓴다")
                .containsExactly("select users for update of ue1_0", "update billing_store_reads",
                        "insert billing_subscriptions on conflict returning");
        long expireTicket = ticket(user);
        soft.assertThat(statementsOf(() -> billing.expireStore(user, now, expireTicket)))
                .containsExactly("select users for update of ue1_0", "update billing_store_reads", "update billing_subscriptions");
        soft.assertAll();
    }

    // ---- 도움 ----

    private static final Pattern INSERT = Pattern.compile("^insert into (\\w+)\\b.*");
    private static final Pattern UPDATE = Pattern.compile("^update (\\w+)\\b.*");
    private static final Pattern DELETE = Pattern.compile("^delete from (\\w+)\\b.*");
    private static final Pattern TABLE = Pattern.compile("^(\\w+)\\b.*");
    private static final Pattern LOCK = Pattern.compile(" for update( of \\w+)?( skip locked)?");

    /**
     * 문장을 "<종류> <표>[ 잠금][ on conflict][ returning]" 으로 줄인다. 별칭·열 목록·매개변수 표기는 두 구현이 달라 견주지 않는다.
     * SELECT 의 표는 괄호 밖 FROM 의 첫 표다.
     */
    static String label(String sql) {
        String text = sql.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        String conflict = text.contains(" on conflict") ? " on conflict" : "";
        String returning = text.contains(" returning ") ? " returning" : "";
        Matcher locked = LOCK.matcher(text);
        String lock = locked.find() ? locked.group() : "";
        Matcher matcher;
        if (text.startsWith("select ")) {
            return "select " + outerTable(text) + lock;
        }
        if ((matcher = INSERT.matcher(text)).matches()) {
            return "insert " + matcher.group(1) + conflict + returning;
        }
        if ((matcher = UPDATE.matcher(text)).matches()) {
            return "update " + matcher.group(1) + lock + returning;
        }
        if ((matcher = DELETE.matcher(text)).matches()) {
            return "delete " + matcher.group(1) + returning;
        }
        return text;
    }

    private static String outerTable(String text) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (depth == 0 && text.startsWith(" from ", i)) {
                Matcher matcher = TABLE.matcher(text.substring(i + " from ".length()));
                return matcher.matches() ? matcher.group(1) : "(subquery)";
            }
        }
        return "(none)";
    }

    private List<String> statementsOf(Supplier<?> call) {
        SqlRecorder.STATEMENTS.get().clear();
        call.get();
        List<String> sent = SqlRecorder.STATEMENTS.get().stream().map(BillingRepositoryIT::label).toList();
        SqlRecorder.STATEMENTS.get().clear();
        return sent;
    }

    /** 첫 요청: 트랜잭션 안에서 포트를 부르고, 커밋하거나 되돌릴 때까지 열어 둔다. */
    private final class Race<T> {
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        private final CountDownLatch done = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private volatile boolean rollback;
        private final Future<T> result;

        Race(Supplier<T> call) {
            TransactionTemplate transaction = new TransactionTemplate(transactionManager);
            result = pool.submit(() -> transaction.execute((TransactionStatus tx) -> {
                T value = call.get();
                done.countDown();
                await(release);
                if (rollback) {
                    tx.setRollbackOnly();
                }
                return value;
            }));
            await(done);
        }

        void commit() {
            release.countDown();
        }

        void rollback() {
            rollback = true;
            release.countDown();
        }

        T result() throws Exception {
            return result.get(20, TimeUnit.SECONDS);
        }
    }

    private <T> Race<T> holdOpen(Supplier<T> call) {
        return new Race<>(call);
    }

    private UUID member() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status,email) VALUES (?,'active',?)", id, id + "@example.test");
        return id;
    }

    /** 이 회원의 RevenueCat 조회 순번 하나. */
    private long ticket(UUID user) {
        return billing.issueStoreRead(user).orElseThrow();
    }

    /** 순번 줄의 「매긴 순번 반영한 순번」. */
    private String reads(UUID user) {
        return jdbc.queryForObject("SELECT issued || ' ' || applied FROM billing_store_reads WHERE user_id=?", String.class, user);
    }

    /** App Store 월 구독 상태. */
    private StoreState store(BillingRules.Status status, Instant periodEnd) {
        return new StoreState(BillingRules.PROVIDER_APPLE, "acttub_pro_monthly", "txn-" + status.db(), status,
                periodEnd.minus(Duration.ofDays(30)), periodEnd, null);
    }

    /** 월 요금제 구독 하나. {@code periodEnd} 가 null 이면 기간이 없다. 카드 키는 {@code k1:key} 다. */
    private UUID subscription(UUID user, String status, String provider, Instant periodEnd) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO billing_subscriptions(id,user_id,status,provider,customer_key,billing_key,amount,current_period_end,
                    created_at,updated_at)
                VALUES (?,?,?,?,?,'k1:key',3900,?,?,?)
                """, id, user, status, provider, "ck-" + id, periodEnd == null ? null : at(periodEnd), at(now), at(now));
        return id;
    }

    private void grant(UUID user, Instant startsAt, Instant endsAt) {
        jdbc.update("INSERT INTO billing_pro_grants(id,user_id,starts_at,ends_at,reason) VALUES (?,?,?,?,'test')",
                UUID.randomUUID(), user, at(startsAt), at(endsAt));
    }

    private static Checkout checkout(UUID user, String stateHash, Instant expiresAt) {
        UUID id = UUID.randomUUID();
        return new Checkout(id, user, stateHash, BillingRules.Purpose.CHANGE_CARD, "ck-" + user, "order-" + id, expiresAt,
                BillingRules.Plan.YEARLY);
    }

    private static Payment payment(UUID subscription, UUID user, String orderId, String status, Instant periodStart,
            int attempt) {
        return new Payment(UUID.randomUUID(), subscription, user, orderId, "renewal", 3900, status, periodStart,
                periodStart.plus(Duration.ofDays(30)), attempt);
    }

    /** "<상태> <효과> <승인 시각>" */
    private String payment(String orderId) {
        return jdbc.queryForObject("SELECT status || ' ' || effect || ' ' || approved_at FROM billing_payments WHERE order_id=?",
                String.class, orderId);
    }

    private List<String> effects() {
        return jdbc.queryForList("SELECT order_id || ' ' || coalesce(effect,'-') FROM billing_payments ORDER BY attempt", String.class);
    }

    /** 지금부터 한 달의 첫 결제(unknown). */
    private Payment first(UUID subscription, UUID user, String orderId) {
        return new Payment(UUID.randomUUID(), subscription, user, orderId, "first", 3900, "unknown", now,
                now.plus(Duration.ofDays(30)), 1);
    }

    private String planAndAmount(UUID id) {
        return jdbc.queryForObject("SELECT plan || ' ' || amount FROM billing_subscriptions WHERE id=?", String.class, id);
    }

    /** "<상태> <기간 시작> <기간 끝> <해지 시각> <재시도 수> <다음 재시도>" — 비면 "-". */
    private String state(UUID id) {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT status, current_period_start AS s, current_period_end AS e, canceled_at AS c, retry_count AS r,
                       next_retry_at AS n
                FROM billing_subscriptions WHERE id=?
                """, id);
        return row.get("status") + " " + text(row.get("s")) + " " + text(row.get("e")) + " " + text(row.get("c")) + " "
                + row.get("r") + " " + text(row.get("n"));
    }

    private static String text(Object value) {
        if (value == null) {
            return "-";
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toInstant().toString();
        }
        if (value instanceof OffsetDateTime offset) {
            return offset.toInstant().toString();
        }
        return value.toString();
    }

    private Instant instant(String sql, Object... args) {
        return jdbc.queryForObject(sql, OffsetDateTime.class, args).toInstant();
    }

    /** 조건부 쓰기에 넘길 읽어 둔 구독. */
    private Subscription read(UUID id) {
        return billing.findById(id).orElseThrow();
    }

    private static OffsetDateTime at(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exc) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exc);
        }
    }

    /** 그 표(빈 문자열이면 아무 표)를 쓰는 문장이 잠금을 기다리면 그 문장을 소문자로 낸다. */
    private String awaitStatementWaitingOn(String table) throws Exception {
        Instant deadline = Instant.now().plusSeconds(10);
        while (Instant.now().isBefore(deadline)) {
            List<String> waiting = jdbc.queryForList("""
                    SELECT query FROM pg_stat_activity
                    WHERE datname=current_database() AND wait_event_type='Lock'
                      AND query ILIKE ?
                    """, String.class, "%" + table + "%");
            if (!waiting.isEmpty()) {
                return waiting.getFirst().strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
            }
            Thread.sleep(10);
        }
        throw new AssertionError("뒤의 요청이 앞의 잠금 뒤에서 기다리지 않았다");
    }
}
