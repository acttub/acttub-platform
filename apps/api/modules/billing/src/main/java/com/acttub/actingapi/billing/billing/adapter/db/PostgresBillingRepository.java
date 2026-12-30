package com.acttub.actingapi.billing.billing.adapter.db;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import com.acttub.actingapi.account.auth.app.AccountRowLock;
import com.acttub.actingapi.billing.billing.app.BillingRepository;
import com.acttub.actingapi.billing.billing.domain.BillingRules;
import com.acttub.actingapi.billing.billing.domain.StoreState;
import com.acttub.actingapi.billing.billing.schema.BillingCheckoutEntity;
import com.acttub.actingapi.billing.billing.schema.BillingPaymentEntity;
import com.acttub.actingapi.billing.billing.schema.BillingSubscriptionEntity;
import com.acttub.actingapi.account.consent.app.TermsPublication;
import com.acttub.actingapi.platform.persistence.NativeTuples;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 앱 Pro 정기결제의 장부(V64, SOMA-818). 자기 표 넷(구독·카드 등록 창·결제·Pro 부여)은 Spring Data·JPQL·HQL 로 읽고 쓴다. 구독과
 * 카드 등록 창의 상태를 바꾸는 조건부 갱신은 {@link PostgresBillingStatusTransitions} 에 모여 있고 모두 한 문장이다.
 *
 * <p>native SQL 로 남은 것: 다른 기능의 표({@code users}·{@code user_profiles}·{@code consent_documents})를 읽거나 잠그는 문장,
 * 갱신할 구독, 결과를 확인할 결제, 환불 알림이 남은 결제를 {@code SKIP LOCKED} 로 집으며 고치는 점유 문장 셋(HQL 은 서브쿼리 안에서 잠그지 못해 읽고 쓰는 두
 * 문장이 된다), 활성 계정만 넣는 스토어 구독 upsert({@code insert … select … on conflict do update}, HQL 이 풀지 못한다)
 * (apps/api/CONTRACT.md §5-9).
 */
@Repository
class PostgresBillingRepository implements BillingRepository {
    private static final String PAYMENT_COLUMNS = """
            id, subscription_id, user_id, order_id, kind, amount, status, period_start, period_end, attempt
            """;

    private final EntityManager entityManager;
    private final BillingSubscriptionJpaRepository subscriptions;
    private final BillingCheckoutJpaRepository checkouts;
    private final BillingPaymentJpaRepository payments;
    private final BillingProGrantJpaRepository grants;
    private final BillingStoreReadJpaRepository storeReads;
    private final PostgresBillingStatusTransitions transitions;
    private final TransactionTemplate transaction;

    private final AccountRowLock accountRows;

    private final TermsPublication terms;

    PostgresBillingRepository(EntityManager entityManager, BillingSubscriptionJpaRepository subscriptions,
            BillingCheckoutJpaRepository checkouts, BillingPaymentJpaRepository payments, BillingProGrantJpaRepository grants,
            BillingStoreReadJpaRepository storeReads,
            PostgresBillingStatusTransitions transitions,
            PlatformTransactionManager transactionManager,
            AccountRowLock accountRows,
            TermsPublication terms) {
        this.terms = terms;
        this.accountRows = accountRows;
        this.entityManager = entityManager;
        this.subscriptions = subscriptions;
        this.checkouts = checkouts;
        this.payments = payments;
        this.grants = grants;
        this.storeReads = storeReads;
        this.transitions = transitions;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public Optional<Subscription> find(UUID userId) {
        return transaction.execute(tx -> subscriptions.findByUserId(userId).map(PostgresBillingRepository::subscription));
    }

    @Override
    public Optional<Subscription> findById(UUID subscriptionId) {
        return transaction.execute(tx -> subscriptions.findById(subscriptionId).map(PostgresBillingRepository::subscription));
    }

    @Override
    public Optional<String> displayName(UUID userId) {
        return transaction.execute(tx -> {
            var rows = entityManager.createNativeQuery("""
                    SELECT COALESCE(NULLIF(btrim(p.name), ''), NULLIF(btrim(u.nickname), ''))
                    FROM users u LEFT JOIN user_profiles p ON p.user_id = u.id
                    WHERE u.id = :userId
                    """)
                    .setParameter("userId", userId)
                    .getResultList();
            if (rows.isEmpty() || rows.get(0) == null || rows.get(0).toString().isBlank()) {
                return Optional.<String>empty();
            }
            return Optional.of(rows.get(0).toString().strip());
        });
    }

    @Override
    public Optional<String> email(UUID userId) {
        return transaction.execute(tx -> {
            var rows = entityManager.createNativeQuery("SELECT email FROM users WHERE id=:userId")
                    .setParameter("userId", userId)
                    .getResultList();
            if (rows.isEmpty() || rows.get(0) == null) {
                return Optional.<String>empty();
            }
            return Optional.of(rows.get(0).toString());
        });
    }

    @Override
    public Optional<Instant> signedUpAt(UUID userId) {
        return transaction.execute(tx -> {
            var rows = entityManager.createNativeQuery("SELECT created_at FROM users WHERE id=:userId")
                    .setParameter("userId", userId)
                    .getResultList();
            if (rows.isEmpty() || rows.get(0) == null) {
                return Optional.<Instant>empty();
            }
            Object value = rows.get(0);
            if (value instanceof OffsetDateTime offset) {
                return Optional.of(offset.toInstant());
            }
            if (value instanceof Instant direct) {
                return Optional.of(direct);
            }
            return Optional.of(((java.sql.Timestamp) value).toInstant());
        });
    }

    @Override
    public Optional<Instant> termsV2PublishedAt() {
        return transaction.execute(tx -> terms.paidTermsPublishedAt());
    }

    @Override
    public Optional<Instant> grantEnd(UUID userId, Instant now) {
        return transaction.execute(tx -> Optional.ofNullable(grants.latestEnd(userId, now)));
    }

    @Override
    public void openCheckout(Checkout checkout) {
        transaction.executeWithoutResult(tx -> checkouts.open(checkout.id(), checkout.userId(), checkout.stateHash(),
                checkout.purpose().db(), checkout.customerKey(), checkout.orderId(), checkout.expiresAt(), checkout.plan().db()));
    }

    /** 조건부 갱신은 한 문장이고, 집었으면(1행) 같은 트랜잭션에서 그 창을 다시 읽는다 — 이 트랜잭션이 그 행을 잡고 있다. */
    @Override
    public Optional<Checkout> claimCheckout(String stateHash, Instant now) {
        return transaction.execute(tx -> transitions.claimCheckout(stateHash, now) == 0
                ? Optional.<Checkout>empty()
                : checkouts.findByStateHash(stateHash).map(PostgresBillingRepository::checkout));
    }

    @Override
    public Optional<Checkout> findOpenCheckout(String stateHash, Instant now) {
        return transaction.execute(tx -> checkouts.findOpen(stateHash, now).map(PostgresBillingRepository::checkout));
    }

    @Override
    public void finishCheckout(UUID checkoutId, String status, String resultCode, Instant now) {
        transaction.executeWithoutResult(tx -> transitions.finishCheckout(checkoutId, status, resultCode, now));
    }

    @Override
    public UUID saveCard(UUID userId, String customerKey, String sealedBillingKey, String cardCompany,
            String cardNumber, Instant now) {
        return transaction.execute(tx -> {
            if (!lockActiveUser(userId)) {
                return null;
            }
            // upsert 는 한 문장이고, RETURNING 대신 같은 트랜잭션에서 회원의 한 행을 다시 읽는다.
            subscriptions.saveCard(UUID.randomUUID(), userId, customerKey, sealedBillingKey, cardCompany, cardNumber,
                    (int) BillingRules.AMOUNT, now);
            return subscriptions.idOf(userId).orElseThrow();
        });
    }

    /**
     * 카드 저장·탈퇴와 같은 순서로 users 행 다음에 구독 줄을 {@code FOR UPDATE} 로 잡은 뒤 조건을 본다. 결제 INSERT 의 외래 키 확인이
     * users 행을 잡으므로, 구독 줄을 먼저 잡으면 users → 구독 순서로 오는 카드 저장·탈퇴와 서로 기다린다. 같은 사람의 다른 첫 결제는
     * 이 트랜잭션이 끝날 때까지 기다리고, 그다음 문장들이 새 스냅숏으로 이 결제를 본다. 잠금 없이 조건부 INSERT 한 문장으로 쓰면 둘이
     * 서로의 미확정 결제를 못 보고 함께 넣는다.
     */
    @Override
    public FirstPaymentOpening openFirstPayment(Payment payment, BillingRules.Plan plan, Instant now) {
        return transaction.execute(tx -> {
            if (!lockActiveUser(payment.userId())) {
                return FirstPaymentOpening.WITHDRAWN;
            }
            BillingSubscriptionEntity row = subscriptions.lockById(payment.subscriptionId())
                    .orElseThrow(() -> new EmptyResultDataAccessException(1));
            if (!BillingRules.PROVIDER_TOSS.equals(row.getProvider())
                    || BillingRules.Status.of(row.getStatus()) != BillingRules.Status.EXPIRED) {
                return FirstPaymentOpening.SUBSCRIBED;
            }
            if (payments.countUnresolved(payment.userId()) > 0) {
                return FirstPaymentOpening.PENDING;
            }
            subscriptions.choosePlan(payment.subscriptionId(), plan.db(), (int) plan.amount(), now);
            payments.insert(payment.id(), payment.subscriptionId(), payment.userId(), payment.orderId(), payment.kind(),
                    (int) payment.amount(), payment.status(), payment.periodStart(), payment.periodEnd(), payment.attempt());
            return FirstPaymentOpening.OPENED;
        });
    }

    /** 첫 문장으로 탈퇴와 같은 users 행을 잡는다. 탈퇴가 먼저 끝났어도 승인된 결제는 done 으로 적는다. */
    @Override
    public PaidEffect finishFirstPayment(Payment payment, String approvedAt, Instant now) {
        return transaction.execute(tx -> {
            boolean active = lockActiveUser(payment.userId());
            return finishPaid(payment, approvedAt, now, () -> active && transitions.activate(payment.subscriptionId(),
                    payment.periodStart(), payment.periodEnd(), now) == 1);
        });
    }

    /** 탈퇴도 같은 구독 줄을 고치므로 users 행을 잡지 않는다. 탈퇴가 먼저 끝났으면 줄이 expired 라 넘기지 않는다. */
    @Override
    public PaidEffect finishRenewal(Payment payment, String approvedAt, Instant now) {
        return transaction.execute(tx -> finishPaid(payment, approvedAt, now, () -> transitions.advance(payment.subscriptionId(),
                payment.periodStart(), payment.periodEnd(), now) == 1));
    }

    /** done(effect pending)을 적고 구독 기간으로 만든다. 됐으면 served 로 적고, 안 됐으면 환불 알림을 기다리는 pending 으로 둔다. */
    private PaidEffect finishPaid(Payment payment, String approvedAt, Instant now, BooleanSupplier serve) {
        if (payments.finish(payment.orderId(), "done", approvedAt, null, now) == 0) {
            return PaidEffect.ALREADY_DONE;
        }
        if (!serve.getAsBoolean()) {
            return PaidEffect.UNSERVED;
        }
        payments.settle(payment.orderId(), "served", now);
        return PaidEffect.SERVED;
    }

    /** 탈퇴와 같은 users 행을 잡고 아직 활성인지 본다 — 탈퇴가 먼저 끝났으면 쓰지 않는다(CONTRACT 32, common 「탈퇴와 겹친 쓰기」). */
    private boolean lockActiveUser(UUID userId) {
        return accountRows.lockActive(userId);
    }

    @Override
    public boolean advance(UUID subscriptionId, Instant periodStart, Instant periodEnd, Instant now) {
        Integer updated = transaction.execute(tx -> transitions.advance(subscriptionId, periodStart, periodEnd, now));
        return updated != null && updated == 1;
    }

    @Override
    public boolean markPastDue(Subscription read, int retryCount, Instant nextRetryAt, Instant now) {
        Integer updated = transaction.execute(tx -> transitions.markPastDue(read.id(), read.status().db(), read.periodEnd(),
                read.retryCount(), retryCount, nextRetryAt, now));
        return updated != null && updated == 1;
    }

    @Override
    public boolean expire(Subscription read, Instant now) {
        Integer updated = transaction.execute(tx -> transitions.expire(read.id(), read.status().db(), read.periodEnd(),
                read.retryCount(), now));
        return updated != null && updated == 1;
    }

    @Override
    public void dropUnpaidKey(UUID subscriptionId, Instant now) {
        transaction.executeWithoutResult(tx -> subscriptions.dropUnpaidKey(subscriptionId, now));
    }

    @Override
    public boolean cancel(UUID subscriptionId, Instant now) {
        Integer updated = transaction.execute(tx -> transitions.cancel(subscriptionId, now));
        return updated != null && updated == 1;
    }

    @Override
    public Optional<UUID> claimDue(Instant now, Duration lease) {
        return transaction.execute(tx -> first(NativeTuples.list(entityManager.createNativeQuery("""
                UPDATE billing_subscriptions SET lease_until=CAST(:until AS timestamptz)
                WHERE id = (
                    SELECT s.id FROM billing_subscriptions s
                    WHERE s.provider='toss'
                      AND ((s.status IN ('active','canceled') AND s.current_period_end <= CAST(:now AS timestamptz))
                           OR (s.status='past_due' AND s.next_retry_at <= CAST(:now AS timestamptz)))
                      AND (s.lease_until IS NULL OR s.lease_until < CAST(:now AS timestamptz))
                      -- 결과를 모르는 결제가 있으면 그 결제를 먼저 확인한다(같은 키로 다시 묻는 쪽이 맡는다).
                      AND NOT EXISTS (SELECT 1 FROM billing_payments p
                                      WHERE p.subscription_id=s.id AND p.status NOT IN ('done','failed'))
                    ORDER BY s.current_period_end
                    LIMIT 1
                    FOR UPDATE OF s SKIP LOCKED)
                RETURNING id
                """, Tuple.class)
                .setParameter("until", at(now.plus(lease)))
                .setParameter("now", at(now)))).map(row -> row.get("id", UUID.class)));
    }

    @Override
    public boolean claim(UUID subscriptionId, Instant now, Duration lease) {
        Integer claimed = transaction.execute(tx -> subscriptions.claim(subscriptionId, now, now.plus(lease)));
        return claimed != null && claimed == 1;
    }

    @Override
    public void release(UUID subscriptionId) {
        transaction.executeWithoutResult(tx -> subscriptions.release(subscriptionId));
    }

    @Override
    public boolean insertPayment(Payment payment) {
        Integer inserted = transaction.execute(tx -> payments.insert(payment.id(), payment.subscriptionId(), payment.userId(),
                payment.orderId(), payment.kind(), (int) payment.amount(), payment.status(), payment.periodStart(),
                payment.periodEnd(), payment.attempt()));
        return inserted != null && inserted == 1;
    }

    @Override
    public Optional<Payment> findPayment(String orderId) {
        return transaction.execute(tx -> payments.findByOrderId(orderId).map(PostgresBillingRepository::payment));
    }

    @Override
    public boolean hasUnresolvedPayment(UUID userId) {
        return transaction.execute(tx -> payments.countUnresolved(userId) > 0);
    }

    @Override
    public Optional<Payment> lastPayment(UUID subscriptionId, Instant periodStart) {
        return transaction.execute(tx -> payments.findFirstBySubscriptionIdAndPeriodStartOrderByAttemptDesc(subscriptionId,
                periodStart).map(PostgresBillingRepository::payment));
    }

    @Override
    public void finishPayment(String orderId, String status, String approvedAt, String failureCode, Instant now) {
        transaction.executeWithoutResult(tx -> payments.finish(orderId, status, approvedAt, failureCode, now));
    }

    @Override
    public Optional<Payment> claimUnknownPayment(Instant now, Duration quietFor, int maxChecks) {
        return transaction.execute(tx -> first(NativeTuples.list(entityManager.createNativeQuery("""
                UPDATE billing_payments SET check_count=check_count+1, updated_at=CAST(:now AS timestamptz)
                WHERE id = (
                    SELECT id FROM billing_payments
                    WHERE status NOT IN ('done','failed') AND updated_at < CAST(:quiet AS timestamptz)
                      AND check_count < :maxChecks
                    ORDER BY updated_at
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED)
                RETURNING
                """ + PAYMENT_COLUMNS, Tuple.class)
                .setParameter("now", at(now))
                .setParameter("quiet", at(now.minus(quietFor)))
                .setParameter("maxChecks", maxChecks))).map(PostgresBillingRepository::payment));
    }

    @Override
    public void markRefundAlerted(String orderId, Instant now) {
        transaction.executeWithoutResult(tx -> payments.settle(orderId, "refund", now));
    }

    @Override
    public Optional<Payment> claimUnsettledPayment(Instant now, Duration quietFor) {
        return transaction.execute(tx -> first(NativeTuples.list(entityManager.createNativeQuery("""
                UPDATE billing_payments SET updated_at=CAST(:now AS timestamptz)
                WHERE id = (
                    SELECT id FROM billing_payments
                    WHERE status='done' AND effect='pending' AND updated_at < CAST(:quiet AS timestamptz)
                    ORDER BY updated_at
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED)
                RETURNING
                """ + PAYMENT_COLUMNS, Tuple.class)
                .setParameter("now", at(now))
                .setParameter("quiet", at(now.minus(quietFor))))).map(PostgresBillingRepository::payment));
    }

    private static <T> Optional<T> first(List<T> rows) {
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private static OffsetDateTime at(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(Tuple row, String column) {
        Object value = row.get(column);
        if (value == null) {
            return null;
        }
        if (value instanceof OffsetDateTime offset) {
            return offset.toInstant();
        }
        if (value instanceof Instant direct) {
            return direct;
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toInstant();
        }
        throw new IllegalStateException("unexpected timestamp type for " + column);
    }

    // ── 스토어 구독(apple·google, RevenueCat) ──────────────────────

    /** 값이 없을 때 null 을 바인딩하면 드라이버가 타입을 못 정하므로 SQL 자리에 NULL 을 바로 쓴다. */
    private static String timestampOrNull(String name, Instant value) {
        return value == null ? "NULL" : "CAST(:" + name + " AS timestamptz)";
    }

    private static void bindTimestamp(jakarta.persistence.Query query, String name, Instant value) {
        if (value != null) {
            query.setParameter(name, at(value));
        }
    }

    @Override
    public OptionalLong issueStoreRead(UUID userId) {
        // 활성 사용자일 때만 순번을 매긴다(탈퇴한 사람의 늦은 웹훅은 묻지도 쓰지도 않는다). 행 하나를 잠깐 잡는 한 문장이다.
        List<Tuple> rows = transaction.execute(tx -> NativeTuples.list(entityManager.createNativeQuery("""
                INSERT INTO billing_store_reads(user_id,issued,applied)
                SELECT id,1,0 FROM users WHERE id=:userId AND status='active'
                ON CONFLICT (user_id) DO UPDATE SET issued=billing_store_reads.issued+1
                RETURNING issued
                """, Tuple.class)
                .setParameter("userId", userId)));
        return rows.isEmpty() ? OptionalLong.empty() : OptionalLong.of(((Number) rows.get(0).get("issued")).longValue());
    }

    @Override
    public boolean settleStoreRead(UUID userId, long ticket) {
        return transaction.execute(tx -> lockActiveUser(userId) && storeReads.settle(userId, ticket) > 0);
    }

    /**
     * 탈퇴와 같은 계정 행을 먼저 잠근 뒤 순번을 확인하고 같은 트랜잭션에서 결과를 쓴다. 순번 줄의 행 잠금이 한 사람의 쓰기를
     * 커밋까지 줄 세우므로, 쓰는 문장은 앞서 커밋된 조회의 결과를 본다. 순번을 적지 못했으면(뒤에 시작한 조회의 결과가 이미 반영됨)
     * 아무것도 쓰지 않는다.
     */
    @Override
    public StoreSave saveStore(UUID userId, StoreState state, Instant now, long ticket) {
        if (!BillingRules.PROVIDER_APPLE.equals(state.provider()) && !BillingRules.PROVIDER_GOOGLE.equals(state.provider())) {
            throw new IllegalArgumentException("not a store provider");
        }
        return transaction.execute(tx -> {
            if (!lockActiveUser(userId)) {
                return StoreSave.BLOCKED;
            }
            return storeReads.settle(userId, ticket) == 0 ? StoreSave.STALE : upsertStore(userId, state, now);
        });
    }

    @Override
    public boolean expireStore(UUID userId, Instant now, long ticket) {
        return transaction.execute(tx -> lockActiveUser(userId) && storeReads.settle(userId, ticket) > 0
                && transitions.expireStore(userId, now) > 0);
    }

    private StoreSave upsertStore(UUID userId, StoreState state, Instant now) {
        // 활성 사용자일 때만 넣는다(탈퇴한 사람의 늦은 웹훅이 줄을 되살리지 않게). 토스로 이용 중인 줄은 WHERE 가 막는다. 끝난 구매는
        // 이미 줄이 있을 때만 쓴다 — 끝난 옛 구매만으로 새 줄을 만들지 않는다.
        String sql = """
                INSERT INTO billing_subscriptions(id,user_id,status,provider,plan,store_product_id,store_transaction_id,amount,
                    current_period_start,current_period_end,canceled_at,created_at,updated_at)
                SELECT :id,:userId,:status,:provider,:plan,:product,%s,:amount,%s,%s,%s,CAST(:now AS timestamptz),CAST(:now AS timestamptz)
                WHERE EXISTS (SELECT 1 FROM users WHERE id=:userId AND status='active')%s
                ON CONFLICT (user_id) DO UPDATE SET status=EXCLUDED.status, provider=EXCLUDED.provider, plan=EXCLUDED.plan,
                    store_product_id=EXCLUDED.store_product_id, store_transaction_id=EXCLUDED.store_transaction_id,
                    customer_key=NULL, billing_key=NULL, card_company=NULL, card_number=NULL, amount=EXCLUDED.amount,
                    current_period_start=EXCLUDED.current_period_start, current_period_end=EXCLUDED.current_period_end,
                    canceled_at=EXCLUDED.canceled_at, retry_count=0, next_retry_at=NULL, lease_until=NULL,
                    updated_at=EXCLUDED.updated_at
                WHERE billing_subscriptions.provider<>'toss' OR billing_subscriptions.status='expired'
                RETURNING id
                """.formatted(state.storeTransactionId() == null ? "NULL" : ":txn",
                timestampOrNull("start", state.periodStart()), timestampOrNull("end", state.periodEnd()),
                timestampOrNull("canceled", state.canceledAt()),
                state.status() == BillingRules.Status.EXPIRED ? "\n  AND EXISTS (SELECT 1 FROM billing_subscriptions WHERE user_id=:userId)" : "");
        List<Tuple> saved = transaction.execute(tx -> {
            jakarta.persistence.Query query = entityManager.createNativeQuery(sql, Tuple.class)
                    .setParameter("id", UUID.randomUUID())
                    .setParameter("userId", userId)
                    .setParameter("status", state.status().db())
                    .setParameter("provider", state.provider())
                    .setParameter("product", state.productId())
                    .setParameter("plan", BillingRules.Plan.ofStoreProduct(state.productId()).db())
                    .setParameter("amount", (int) BillingRules.storeAmount(state.productId()))
                    .setParameter("now", at(now));
            if (state.storeTransactionId() != null) {
                query.setParameter("txn", state.storeTransactionId());
            }
            bindTimestamp(query, "start", state.periodStart());
            bindTimestamp(query, "end", state.periodEnd());
            bindTimestamp(query, "canceled", state.canceledAt());
            return NativeTuples.list(query);
        });
        return saved.isEmpty() ? StoreSave.BLOCKED : StoreSave.SAVED;
    }

    private static Subscription subscription(BillingSubscriptionEntity row) {
        return new Subscription(
                row.getId(),
                row.getUserId(),
                BillingRules.Status.of(row.getStatus()),
                row.getCustomerKey(),
                row.getBillingKey(),
                row.getCardCompany(),
                row.getCardNumber(),
                row.getAmount(),
                row.getCurrentPeriodStart(),
                row.getCurrentPeriodEnd(),
                row.getCanceledAt(),
                row.getRetryCount(),
                row.getNextRetryAt(),
                row.getProvider(),
                BillingRules.Plan.ofDb(row.getPlan()));
    }

    private static Checkout checkout(BillingCheckoutEntity row) {
        return new Checkout(
                row.getId(),
                row.getUserId(),
                row.getStateHash(),
                BillingRules.Purpose.of(row.getPurpose()),
                row.getCustomerKey(),
                row.getOrderId(),
                row.getExpiresAt(),
                BillingRules.Plan.ofDb(row.getPlan()));
    }

    private static Payment payment(BillingPaymentEntity row) {
        return new Payment(
                row.getId(),
                row.getSubscriptionId(),
                row.getUserId(),
                row.getOrderId(),
                row.getKind(),
                row.getAmount(),
                row.getStatus(),
                row.getPeriodStart(),
                row.getPeriodEnd(),
                row.getAttempt());
    }

    private static Payment payment(Tuple row) {
        return new Payment(
                row.get("id", UUID.class),
                row.get("subscription_id", UUID.class),
                row.get("user_id", UUID.class),
                row.get("order_id", String.class),
                row.get("kind", String.class),
                ((Number) row.get("amount")).longValue(),
                row.get("status", String.class),
                instant(row, "period_start"),
                instant(row, "period_end"),
                ((Number) row.get("attempt")).intValue());
    }
}
