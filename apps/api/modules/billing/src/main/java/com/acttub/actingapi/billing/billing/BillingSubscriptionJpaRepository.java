package com.acttub.actingapi.billing.billing;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * {@code billing_subscriptions} 를 읽고 쓰는 문장. 스토어 동기화 외의 상태 변경은 {@code PostgresBillingStatusTransitions} 에 모은다.
 */
interface BillingSubscriptionJpaRepository extends Repository<BillingSubscriptionEntity, UUID> {

    Optional<BillingSubscriptionEntity> findByUserId(UUID userId);

    Optional<BillingSubscriptionEntity> findById(UUID id);

    /** 같은 사람의 첫 결제를 줄 세운다({@code FOR UPDATE}, CONTRACT §5-2). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from BillingSubscriptionEntity s where s.id = :id")
    Optional<BillingSubscriptionEntity> lockById(UUID id);

    @Query("select s.id from BillingSubscriptionEntity s where s.userId = :userId")
    Optional<UUID> idOf(UUID userId);

    /**
     * 카드 저장. 회원당 한 행({@code uq_billing_subscriptions_user})이라 있으면 카드·고객 키·{@code updated_at} 만 바꾸고 토스로
     * 되돌리며 스토어 상품과 거래 칸을 비운다. 상태·요금제·금액·{@code created_at} 은 둔다. 끝나지 않은 스토어 구독 줄은 바꾸지 않는다(0행).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into BillingSubscriptionEntity s (id, userId, status, provider, customerKey, billingKey, cardCompany,
                cardNumber, amount, createdAt, updatedAt)
            values (:id, :userId, 'expired', 'toss', :customerKey, :billingKey, :cardCompany, :cardNumber, :amount, :now, :now)
            on conflict (userId) do update set provider = 'toss', storeProductId = null, storeTransactionId = null,
                billingKey = excluded.billingKey, cardCompany = excluded.cardCompany, cardNumber = excluded.cardNumber,
                customerKey = excluded.customerKey, updatedAt = excluded.updatedAt
            where s.provider = 'toss' or s.status = 'expired'
            """)
    int saveCard(UUID id, UUID userId, String customerKey, String billingKey, String cardCompany, String cardNumber,
            int amount, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingSubscriptionEntity s set s.plan = :plan, s.amount = :amount, s.updatedAt = :now
            where s.id = :id and s.provider = 'toss' and s.status = 'expired'
            """)
    int choosePlan(UUID id, String plan, int amount, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingSubscriptionEntity s set s.billingKey = null, s.updatedAt = :now
            where s.id = :id and s.status = 'expired' and s.billingKey is not null
            """)
    int dropUnpaidKey(UUID id, Instant now);

    /** 점유가 비었거나 지난 구독 하나를 점유한다. 1 이면 이 요청이 집었다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingSubscriptionEntity s set s.leaseUntil = :until
            where s.id = :id and (s.leaseUntil is null or s.leaseUntil < :now)
            """)
    int claim(UUID id, Instant now, Instant until);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update BillingSubscriptionEntity s set s.leaseUntil = null where s.id = :id")
    int release(UUID id);

    @NativeQuery("""
            SELECT COALESCE(NULLIF(btrim(p.name), ''), NULLIF(btrim(u.nickname), ''))
            FROM users u LEFT JOIN user_profiles p ON p.user_id = u.id
            WHERE u.id = :userId
            """)
    Optional<String> displayName(UUID userId);

    @NativeQuery("SELECT email FROM users WHERE id=:userId")
    Optional<String> email(UUID userId);

    /** 결과가 정해지지 않은 결제는 재확인이 맡는다. 갱신할 구독을 한 문장으로 집고 점유한다. */
    @NativeQuery("""
            UPDATE billing_subscriptions SET lease_until=CAST(:until AS timestamptz)
            WHERE id = (
                SELECT s.id FROM billing_subscriptions s
                WHERE s.provider='toss'
                  AND ((s.status IN ('active','canceled') AND s.current_period_end <= CAST(:now AS timestamptz))
                       OR (s.status='past_due' AND s.next_retry_at <= CAST(:now AS timestamptz)))
                  AND (s.lease_until IS NULL OR s.lease_until < CAST(:now AS timestamptz))
                  -- 결과를 모르는 결제가 있으면 그 결제를 먼저 확인한다(다시 묻는 쪽이 맡는다).
                  AND NOT EXISTS (SELECT 1 FROM billing_payments p
                                  WHERE p.subscription_id=s.id AND p.status NOT IN ('done','failed'))
                ORDER BY s.current_period_end
                LIMIT 1
                FOR UPDATE OF s SKIP LOCKED)
            RETURNING id
            """)
    Optional<UUID> claimDue(OffsetDateTime now, OffsetDateTime until);

    /**
     * 탈퇴한 회원과 이용 중인 토스 구독은 건드리지 않는다. 연체 중인 토스 구독은 유효한 스토어 구독만 넘겨받는다.
     * 먼저 읽은 상태가 뒤늦게 도착해도 store_read_at 이후의 값을 덮지 않는다.
     */
    @NativeQuery("""
            INSERT INTO billing_subscriptions(id,user_id,status,provider,plan,store_product_id,store_transaction_id,store_read_at,
                amount,current_period_start,current_period_end,canceled_at,created_at,updated_at)
            SELECT :id,:userId,:status,:provider,:plan,:product,CAST(:txn AS text),CAST(:readAt AS timestamptz),
                :amount,CAST(:start AS timestamptz),CAST(:end AS timestamptz),CAST(:canceled AS timestamptz),
                CAST(:readAt AS timestamptz),CAST(:readAt AS timestamptz)
            WHERE EXISTS (SELECT 1 FROM users WHERE id=:userId AND status='active')
            ON CONFLICT (user_id) DO UPDATE SET status=EXCLUDED.status, provider=EXCLUDED.provider, plan=EXCLUDED.plan,
                store_product_id=EXCLUDED.store_product_id, store_transaction_id=EXCLUDED.store_transaction_id,
                store_read_at=EXCLUDED.store_read_at,
                customer_key=NULL, billing_key=NULL, card_company=NULL, card_number=NULL, amount=EXCLUDED.amount,
                current_period_start=EXCLUDED.current_period_start, current_period_end=EXCLUDED.current_period_end,
                canceled_at=EXCLUDED.canceled_at, retry_count=0, next_retry_at=NULL, lease_until=NULL,
                updated_at=EXCLUDED.updated_at
            WHERE (billing_subscriptions.provider<>'toss' OR billing_subscriptions.status='expired'
                    OR (billing_subscriptions.status='past_due' AND EXCLUDED.status IN ('active','canceled')))
                AND (billing_subscriptions.store_read_at IS NULL OR billing_subscriptions.store_read_at<=EXCLUDED.store_read_at)
            RETURNING id
            """)
    Optional<UUID> saveStore(UUID id, UUID userId, String status, String provider, String plan, String product, String txn,
            OffsetDateTime readAt, int amount, OffsetDateTime start, OffsetDateTime end, OffsetDateTime canceled);
}
