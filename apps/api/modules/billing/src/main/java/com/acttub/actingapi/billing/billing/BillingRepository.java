package com.acttub.actingapi.billing.billing;

import static com.acttub.actingapi.platform.persistence.NativeTuples.instant;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

import com.acttub.actingapi.account.auth.AccountRowLock;
import jakarta.persistence.Tuple;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 구독·카드 등록·결제 장부의 트랜잭션 경계. 토스 호출 사이마다 한 번씩 커밋한다.
 * 구독과 카드 등록 창의 상태를 바꾸는 조건은 {@link PostgresBillingStatusTransitions}에 둔다.
 */
@Repository
class BillingRepository {
    private final BillingSubscriptionJpaRepository subscriptions;
    private final BillingCheckoutJpaRepository checkouts;
    private final BillingPaymentJpaRepository payments;
    private final BillingProGrantJpaRepository grants;
    private final PostgresBillingStatusTransitions transitions;
    private final TransactionTemplate transaction;
    private final AccountRowLock accountRows;

    BillingRepository(BillingSubscriptionJpaRepository subscriptions, BillingCheckoutJpaRepository checkouts,
            BillingPaymentJpaRepository payments, BillingProGrantJpaRepository grants,
            PostgresBillingStatusTransitions transitions, PlatformTransactionManager transactionManager,
            AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.subscriptions = subscriptions;
        this.checkouts = checkouts;
        this.payments = payments;
        this.grants = grants;
        this.transitions = transitions;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Transactional(readOnly = true)
    public Optional<Subscription> find(UUID userId) {
        return subscriptions.findByUserId(userId).map(BillingRepository::subscription);
    }

    @Transactional(readOnly = true)
    public Optional<Subscription> findById(UUID subscriptionId) {
        return subscriptions.findById(subscriptionId).map(BillingRepository::subscription);
    }

    @Transactional(readOnly = true)
    public Optional<String> displayName(UUID userId) {
        return subscriptions.displayName(userId).filter(name -> !name.isBlank()).map(String::strip);
    }

    @Transactional(readOnly = true)
    public Optional<String> email(UUID userId) {
        return subscriptions.email(userId);
    }

    @Transactional(readOnly = true)
    public Optional<Instant> grantEnd(UUID userId, Instant now) {
        return Optional.ofNullable(grants.latestEnd(userId, now));
    }

    public void openCheckout(Checkout checkout) {
        transaction.executeWithoutResult(tx -> checkouts.open(checkout.id(), checkout.userId(), checkout.stateHash(),
                checkout.purpose().db(), checkout.customerKey(), checkout.orderId(), checkout.expiresAt(), checkout.plan().db()));
    }

    /** 조건부 갱신은 한 문장이고, 집었으면(1행) 같은 트랜잭션에서 그 창을 다시 읽는다 — 이 트랜잭션이 그 행을 잡고 있다. */
    public Optional<Checkout> claimCheckout(String stateHash, Instant now) {
        return transaction.execute(tx -> transitions.claimCheckout(stateHash, now) == 0
                ? Optional.<Checkout>empty()
                : checkouts.findByStateHash(stateHash).map(BillingRepository::checkout));
    }

    @Transactional(readOnly = true)
    public Optional<Checkout> findOpenCheckout(String stateHash, Instant now) {
        return checkouts.findOpen(stateHash, now).map(BillingRepository::checkout);
    }

    public void finishCheckout(UUID checkoutId, String status, String resultCode, Instant now) {
        transaction.executeWithoutResult(tx -> transitions.finishCheckout(checkoutId, status, resultCode, now));
    }

    public UUID saveCard(UUID userId, String customerKey, String sealedBillingKey, String cardCompany,
            String cardNumber, Instant now) {
        return transaction.execute(tx -> {
            if (!accountRows.lockActive(userId)) {
                return null;
            }
            // upsert 는 한 문장이고, RETURNING 대신 같은 트랜잭션에서 회원의 한 행을 다시 읽는다.
            int saved = subscriptions.saveCard(UUID.randomUUID(), userId, customerKey, sealedBillingKey, cardCompany, cardNumber,
                    (int) BillingRules.AMOUNT, now);
            return saved == 0 ? null : subscriptions.idOf(userId).orElseThrow();
        });
    }

    /**
     * 카드 저장·탈퇴와 같은 순서로 users 행 다음에 구독 줄을 {@code FOR UPDATE} 로 잡은 뒤 조건을 본다. 결제 INSERT 의 외래 키 확인이
     * users 행을 잡으므로, 구독 줄을 먼저 잡으면 users → 구독 순서로 오는 카드 저장·탈퇴와 서로 기다린다. 같은 사람의 다른 첫 결제는
     * 이 트랜잭션이 끝날 때까지 기다리고, 그다음 문장들이 새 스냅숏으로 이 결제를 본다. 잠금 없이 조건부 INSERT 한 문장으로 쓰면 둘이
     * 서로의 미확정 결제를 못 보고 함께 넣는다.
     */
    public FirstPaymentOpening openFirstPayment(Payment payment, BillingRules.Plan plan, Instant now) {
        return transaction.execute(tx -> {
            if (!accountRows.lockActive(payment.userId())) {
                return FirstPaymentOpening.WITHDRAWN;
            }
            BillingSubscriptionEntity row = subscriptions.lockById(payment.subscriptionId())
                    .orElseThrow(() -> new EmptyResultDataAccessException(1));
            if (!BillingRules.PROVIDER_TOSS.equals(row.provider)
                    || BillingRules.Status.of(row.status) != BillingRules.Status.EXPIRED) {
                return FirstPaymentOpening.SUBSCRIBED;
            }
            if (payments.countUnresolved(payment.userId()) > 0) {
                return FirstPaymentOpening.PENDING;
            }
            subscriptions.choosePlan(payment.subscriptionId(), plan.db(), (int) plan.amount(), now);
            insert(payment);
            return FirstPaymentOpening.OPENED;
        });
    }

    /** 첫 문장으로 탈퇴와 같은 users 행을 잡는다. 탈퇴가 먼저 끝났어도 승인된 결제는 done 으로 적는다. */
    public PaidEffect finishFirstPayment(Payment payment, String approvedAt, Instant now) {
        return transaction.execute(tx -> {
            boolean active = accountRows.lockActive(payment.userId());
            return finishPaid(payment, approvedAt, now, () -> active && transitions.activate(payment.subscriptionId(),
                    payment.periodStart(), payment.periodEnd(), now) == 1);
        });
    }

    /** 탈퇴도 같은 구독 줄을 고치므로 users 행을 잡지 않는다. 탈퇴가 먼저 끝났으면 줄이 expired 라 넘기지 않는다. */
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

    private boolean changed(IntSupplier update) {
        return Integer.valueOf(1).equals(transaction.execute(tx -> update.getAsInt()));
    }

    public boolean advance(UUID subscriptionId, Instant periodStart, Instant periodEnd, Instant now) {
        return changed(() -> transitions.advance(subscriptionId, periodStart, periodEnd, now));
    }

    public boolean markPastDue(Subscription read, int retryCount, Instant nextRetryAt, Instant now) {
        return changed(() -> transitions.markPastDue(read.id(), read.status().db(), read.periodEnd(),
                read.retryCount(), retryCount, nextRetryAt, now));
    }

    public boolean expire(Subscription read, Instant now) {
        return changed(() -> transitions.expire(read.id(), read.status().db(), read.periodEnd(),
                read.retryCount(), now));
    }

    public void dropUnpaidKey(UUID subscriptionId, Instant now) {
        transaction.executeWithoutResult(tx -> subscriptions.dropUnpaidKey(subscriptionId, now));
    }

    public boolean cancel(UUID subscriptionId, Instant now) {
        return changed(() -> transitions.cancel(subscriptionId, now));
    }

    public Optional<UUID> claimDue(Instant now, Duration lease) {
        return transaction.execute(tx -> subscriptions.claimDue(at(now), at(now.plus(lease))));
    }

    public boolean claim(UUID subscriptionId, Instant now, Duration lease) {
        return changed(() -> subscriptions.claim(subscriptionId, now, now.plus(lease)));
    }

    public void release(UUID subscriptionId) {
        transaction.executeWithoutResult(tx -> subscriptions.release(subscriptionId));
    }

    public boolean insertPayment(Payment payment) {
        return changed(() -> insert(payment));
    }

    private int insert(Payment payment) {
        return payments.insert(payment.id(), payment.subscriptionId(), payment.userId(), payment.orderId(), payment.kind(),
                (int) payment.amount(), payment.status(), payment.periodStart(), payment.periodEnd(), payment.attempt());
    }

    @Transactional(readOnly = true)
    public Optional<Payment> findPayment(String orderId) {
        return payments.findByOrderId(orderId).map(BillingRepository::payment);
    }

    @Transactional(readOnly = true)
    public boolean hasUnresolvedPayment(UUID userId) {
        return payments.countUnresolved(userId) > 0;
    }

    @Transactional(readOnly = true)
    public Optional<Payment> lastPayment(UUID subscriptionId, Instant periodStart) {
        return payments.findFirstBySubscriptionIdAndPeriodStartOrderByAttemptDesc(subscriptionId,
                periodStart).map(BillingRepository::payment);
    }

    public Optional<Payment> lastServedPayment(UUID subscriptionId) {
        return transaction.execute(tx -> payments.findLastServed(subscriptionId).map(BillingRepository::payment));
    }

    public void finishPayment(String orderId, String status, String approvedAt, String failureCode, Instant now) {
        transaction.executeWithoutResult(tx -> payments.finish(orderId, status, approvedAt, failureCode, now));
    }

    public Optional<UnknownPayment> claimUnknownPayment(Instant now, Duration quietFor, int maxChecks, Duration stuckQuietFor) {
        return transaction.execute(tx -> payments.claimUnknownPayment(at(now), at(now.minus(quietFor)), maxChecks,
                at(now.minus(stuckQuietFor)))
                .map(row -> new UnknownPayment(payment(row), ((Number) row.get("check_count")).intValue())));
    }

    public void markRefundAlerted(String orderId, Instant now) {
        transaction.executeWithoutResult(tx -> payments.settle(orderId, "refund", now));
    }

    public Optional<Payment> claimUnsettledPayment(Instant now, Duration quietFor) {
        return transaction.execute(tx -> payments.claimUnsettledPayment(at(now), at(now.minus(quietFor)))
                .map(BillingRepository::payment));
    }

    private static OffsetDateTime at(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    public StoreSave saveStore(UUID userId, StoreState state, Instant readAt) {
        if (!BillingRules.PROVIDER_APPLE.equals(state.provider()) && !BillingRules.PROVIDER_GOOGLE.equals(state.provider())) {
            throw new IllegalArgumentException("not a store provider");
        }
        return transaction.execute(tx -> subscriptions.saveStore(UUID.randomUUID(), userId, state.status().db(),
                state.provider(), BillingRules.Plan.ofStoreProduct(state.productId()).db(), state.productId(),
                state.storeTransactionId(), at(readAt), (int) BillingRules.storeAmount(state.productId()),
                at(state.periodStart()), at(state.periodEnd()), at(state.canceledAt())).isPresent()
                ? StoreSave.SAVED : StoreSave.BLOCKED);
    }

    public boolean expireStore(UUID userId, Instant readAt) {
        return transaction.execute(tx -> transitions.expireStore(userId, readAt)) > 0;
    }

    private static Subscription subscription(BillingSubscriptionEntity row) {
        return new Subscription(row.getId(), row.userId, BillingRules.Status.of(row.status), row.customerKey, row.billingKey,
                row.cardCompany, row.cardNumber, row.amount, row.currentPeriodStart, row.currentPeriodEnd, row.canceledAt,
                row.retryCount, row.nextRetryAt, row.provider, BillingRules.Plan.ofDb(row.plan));
    }

    private static Checkout checkout(BillingCheckoutEntity row) {
        return new Checkout(row.getId(), row.userId, row.stateHash, BillingRules.Purpose.of(row.purpose), row.customerKey,
                row.orderId, row.expiresAt, BillingRules.Plan.ofDb(row.plan));
    }

    private static Payment payment(BillingPaymentEntity row) {
        return new Payment(row.getId(), row.subscriptionId, row.userId, row.orderId, row.kind, row.amount, row.status,
                row.periodStart, row.periodEnd, row.attempt);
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

    /** @param checks 이번까지 물은 횟수 */
    record UnknownPayment(Payment payment, int checks) {
    }

    enum StoreSave { SAVED, BLOCKED }

    /** 승인된 결제를 done 으로 적은 결과({@link #finishFirstPayment}·{@link #finishRenewal}). */
    enum PaidEffect {
        /** 구독 기간이 됐다(effect served). */
        SERVED,
        /** 돈은 나갔지만 구독 기간이 되지 못했다(effect pending). 부른 쪽이 환불 대상으로 알리고 {@link #markRefundAlerted} 로 적는다. */
        UNSERVED,
        /** 이미 done 이었다. 먼저 적은 쪽이 맡았으므로 아무것도 바꾸지 않았다. */
        ALREADY_DONE
    }

    /** {@link #openFirstPayment} 의 결과. */
    enum FirstPaymentOpening {
        /** 결제를 넣었다. 이 요청이 승인을 요청한다. */
        OPENED,
        /** 이미 구독 중이다(다른 창이 먼저 결제했다). */
        SUBSCRIBED,
        /** 다른 결제의 결과를 아직 모른다. */
        PENDING,
        /** 계정이 활성이 아니다(탈퇴가 먼저 끝났다). */
        WITHDRAWN
    }

    record Subscription(
            UUID id,
            UUID userId,
            BillingRules.Status status,
            String customerKey,
            String sealedBillingKey,
            String cardCompany,
            String cardNumber,
            long amount,
            Instant periodStart,
            Instant periodEnd,
            Instant canceledAt,
            int retryCount,
            Instant nextRetryAt,
            String provider,
            BillingRules.Plan plan) {
        public boolean toss() {
            return BillingRules.PROVIDER_TOSS.equals(provider);
        }
    }

    record Checkout(
            UUID id,
            UUID userId,
            String stateHash,
            BillingRules.Purpose purpose,
            String customerKey,
            String orderId,
            Instant expiresAt,
            BillingRules.Plan plan) {
    }

    record Payment(
            UUID id,
            UUID subscriptionId,
            UUID userId,
            String orderId,
            String kind,
            long amount,
            String status,
            Instant periodStart,
            Instant periodEnd,
            int attempt) {
    }
}
