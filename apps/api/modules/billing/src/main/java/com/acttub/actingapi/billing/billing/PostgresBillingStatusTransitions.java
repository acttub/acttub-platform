package com.acttub.actingapi.billing.billing;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * 구독의 상태({@code billing_subscriptions.status})와 카드 등록 창의 상태({@code billing_checkouts.status})를 바꾸는 UPDATE 는 이
 * 파일에만 둔다({@code StateTransitionTest}). 허용되는 길은 {@code SubscriptionStatusTransition}·{@code CheckoutStatusTransition}
 * 에 있다. 트랜잭션을 열지 않는다 — 부르는 쪽의 것에 참여한다.
 *
 * <p>조건은 SQL 에 그대로 둔다. 조건부 UPDATE 한 문장이 경합에서 진 요청을 0행으로 돌려보낸다(apps/api/CONTRACT.md §5-2).
 *
 * <p>스토어에서 읽은 값은 {@link BillingSubscriptionJpaRepository#saveStore}가 활성 계정인지 확인하며 한 문장으로 저장한다.
 */
interface PostgresBillingStatusTransitions extends Repository<BillingSubscriptionEntity, UUID> {

    // ── 구독 ──────────────────────────────────────────────

    /** 첫 결제로 연다. 구독 전(expired)인 토스 줄만 — 그 사이 다른 길(스토어 웹훅 등)로 바뀐 줄의 기간은 덮지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingSubscriptionEntity s set s.status = 'active', s.currentPeriodStart = :start,
                s.currentPeriodEnd = :end, s.canceledAt = null, s.retryCount = 0, s.nextRetryAt = null, s.updatedAt = :now
            where s.id = :id and s.provider = 'toss' and s.status = 'expired'
            """)
    int activate(UUID id, Instant start, Instant end, Instant now);

    /** 결제하는 동안 해지했으면 해지는 남는다. 기간은 같은 시작에서만 넘긴다. 그 사이 스토어 구독이 넘겨받은 줄은 넘기지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingSubscriptionEntity s
            set s.status = case when s.status = 'canceled' then 'canceled' else 'active' end,
                s.currentPeriodStart = :start, s.currentPeriodEnd = :end, s.retryCount = 0, s.nextRetryAt = null,
                s.updatedAt = :now
            where s.id = :id and s.provider = 'toss' and s.status in ('active', 'canceled', 'past_due')
                and s.currentPeriodEnd = :start
            """)
    int advance(UUID id, Instant start, Instant end, Instant now);

    /**
     * 읽어 둔 구독(상태·기간 끝·재시도 횟수)이 그대로일 때만 바꾼다. 읽은 뒤 다른 시도가 결제해 기간을 넘겼거나 재시도 횟수를 적었으면
     * 0행이다(SOMA-1283).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingSubscriptionEntity s set s.status = 'past_due', s.retryCount = :retry, s.nextRetryAt = :next,
                s.updatedAt = :now
            where s.id = :id and s.status in ('active', 'past_due') and s.status = :readStatus
                and s.retryCount = :readRetry and s.currentPeriodEnd = :readPeriodEnd
            """)
    int markPastDue(UUID id, String readStatus, Instant readPeriodEnd, int readRetry, int retry, Instant next, Instant now);

    /** 읽어 둔 구독이 그대로일 때만 끝내고 빌링키를 지운다. 기간이 없는 줄은 기간 없음 그대로일 때만이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingSubscriptionEntity s set s.status = 'expired', s.billingKey = null, s.nextRetryAt = null,
                s.updatedAt = :now
            where s.id = :id and s.status = :readStatus and s.retryCount = :readRetry
                and s.currentPeriodEnd is not distinct from :readPeriodEnd
            """)
    int expire(UUID id, String readStatus, Instant readPeriodEnd, int readRetry, Instant now);

    /** 읽은 뒤 스토어 구독이 넘겨받은 줄은 해지하지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingSubscriptionEntity s set s.status = 'canceled', s.canceledAt = :now, s.updatedAt = :now
            where s.id = :id and s.provider = 'toss' and s.status = 'active'
            """)
    int cancel(UUID id, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingSubscriptionEntity s set s.status = 'expired', s.canceledAt = null, s.updatedAt = :readAt,
                s.storeReadAt = :readAt
            where s.userId = :userId and s.provider in ('apple', 'google') and s.status <> 'expired'
                and (s.storeReadAt is null or s.storeReadAt <= :readAt)
            """)
    int expireStore(UUID userId, Instant readAt);

    /** 계정을 닫는 트랜잭션에서 더 결제하지 않게 구독을 끝내고 빌링키를 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingSubscriptionEntity s
            set s.status = 'expired', s.billingKey = null, s.nextRetryAt = null, s.updatedAt = instant
            where s.userId = :userId
            """)
    void expireForWithdrawal(UUID userId);

    // ── 카드 등록 창 ──────────────────────────────────────────

    /** 시한 전의 open 창을 processing 으로 바꾼다. 1 이면 이 요청이 집었다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingCheckoutEntity c set c.status = 'processing', c.updatedAt = :now
            where c.stateHash = :stateHash and c.status = 'open' and c.expiresAt > :now
            """)
    int claimCheckout(String stateHash, Instant now);

    /** @param status 콜백의 결과: {@code done}·{@code failed}·{@code unknown}·{@code canceled} */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingCheckoutEntity c set c.status = :status, c.resultCode = :code, c.updatedAt = :now
            where c.id = :id
            """)
    int finishCheckout(UUID id, String status, String code, Instant now);

    /** 탈퇴할 때 열린 창을 닫는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingCheckoutEntity c set c.status = 'failed' where c.userId = :userId and c.status = 'open'
            """)
    void closeOpenCheckoutsForWithdrawal(UUID userId);
}
