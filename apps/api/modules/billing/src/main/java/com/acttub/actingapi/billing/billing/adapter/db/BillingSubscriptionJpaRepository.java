package com.acttub.actingapi.billing.billing.adapter.db;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.billing.billing.schema.BillingSubscriptionEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * {@code billing_subscriptions} 를 읽고 쓰는 문장. 상태를 바꾸는 문장은 여기 두지 않고 {@code PostgresBillingStatusTransitions} 에 모은다.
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
}
