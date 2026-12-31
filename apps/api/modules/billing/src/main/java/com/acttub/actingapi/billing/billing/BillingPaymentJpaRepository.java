package com.acttub.actingapi.billing.billing;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.Tuple;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code billing_payments} 를 읽고 쓰는 문장. 기록·마무리는 한 문장이다(apps/api/CONTRACT.md §5-9). */
interface BillingPaymentJpaRepository extends Repository<BillingPaymentEntity, UUID> {

    /** 같은 주문 번호는 한 번만({@code uq_billing_payments_order}). 1 이면 이번에 넣었다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into BillingPaymentEntity (id, subscriptionId, userId, orderId, kind, amount, status, periodStart, periodEnd,
                attempt)
            values (:id, :subscriptionId, :userId, :orderId, :kind, :amount, :status, :periodStart, :periodEnd, :attempt)
            on conflict (orderId) do nothing
            """)
    int insert(UUID id, UUID subscriptionId, UUID userId, String orderId, String kind, int amount, String status,
            Instant periodStart, Instant periodEnd, int attempt);

    Optional<BillingPaymentEntity> findByOrderId(String orderId);

    @Query("select count(p) from BillingPaymentEntity p where p.userId = :userId and p.status not in ('done', 'failed')")
    long countUnresolved(UUID userId);

    Optional<BillingPaymentEntity> findFirstBySubscriptionIdAndPeriodStartOrderByAttemptDesc(UUID subscriptionId,
            Instant periodStart);

    @Query("""
            select p from BillingPaymentEntity p
            where p.subscriptionId = :subscriptionId and p.status = 'done' and (p.effect is null or p.effect = 'served')
            order by p.periodStart desc, p.attempt desc limit 1
            """)
    Optional<BillingPaymentEntity> findLastServed(UUID subscriptionId);

    /** done 이 된 결제는 다시 바꾸지 않는다. done 으로 적는 결제는 효과(effect)를 pending 으로 둔다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingPaymentEntity p set p.status = :status, p.approvedAt = :approvedAt, p.failureCode = :code,
                p.effect = case when :status = 'done' then 'pending' else p.effect end, p.updatedAt = :now
            where p.orderId = :orderId and p.status <> 'done'
            """)
    int finish(String orderId, String status, String approvedAt, String code, Instant now);

    /** 효과를 아직 내지 않은(pending) done 결제에만 효과를 적는다. 1 이면 이번에 적었다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingPaymentEntity p set p.effect = :effect, p.updatedAt = :now
            where p.orderId = :orderId and p.status = 'done' and p.effect = 'pending'
            """)
    int settle(String orderId, String effect, Instant now);

    String PAYMENT_COLUMNS = """
            id, subscription_id, user_id, order_id, kind, amount, status, period_start, period_end, attempt
            """;

    /** 결과 모름을 재확인하며 횟수를 센다. 상한부터는 더 긴 간격을 둔다. */
    @NativeQuery("""
            UPDATE billing_payments SET check_count=check_count+1, updated_at=CAST(:now AS timestamptz)
            WHERE id = (
                SELECT id FROM billing_payments
                WHERE status NOT IN ('done','failed') AND updated_at <
                  CASE WHEN check_count < :maxChecks THEN CAST(:quiet AS timestamptz) ELSE CAST(:stuckQuiet AS timestamptz) END
                ORDER BY updated_at
                LIMIT 1
                FOR UPDATE SKIP LOCKED)
            RETURNING check_count,
            """ + PAYMENT_COLUMNS)
    Optional<Tuple> claimUnknownPayment(OffsetDateTime now, OffsetDateTime quiet, int maxChecks, OffsetDateTime stuckQuiet);

    /** 돈은 나갔지만 구독에 반영되지 않았고 환불 알림도 남은 결제를 한 건 집는다. */
    @NativeQuery("""
            UPDATE billing_payments SET updated_at=CAST(:now AS timestamptz)
            WHERE id = (
                SELECT id FROM billing_payments
                WHERE status='done' AND effect='pending' AND updated_at < CAST(:quiet AS timestamptz)
                ORDER BY updated_at
                LIMIT 1
                FOR UPDATE SKIP LOCKED)
            RETURNING
            """ + PAYMENT_COLUMNS)
    Optional<Tuple> claimUnsettledPayment(OffsetDateTime now, OffsetDateTime quiet);
}
