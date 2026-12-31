package com.acttub.actingapi.billing.billing;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code billing_pro_grants} 를 읽고 지급한다. 초대 보상과 탈퇴는 부르는 쪽의 트랜잭션을 쓴다. */
interface BillingProGrantJpaRepository extends Repository<BillingProGrantEntity, UUID>, ProGrants {

    /** 지금 걸친 부여 가운데 가장 늦은 끝. 없으면 null. */
    @Query("""
            select max(g.endsAt) from BillingProGrantEntity g
            where g.userId = :userId and g.startsAt <= :now and g.endsAt > :now
            """)
    Instant latestEnd(UUID userId, Instant now);

    @Override
    default void grantMonth(UUID userId, String reason, Instant now) {
        insertMonth(UUID.randomUUID(), userId, reason, now.atOffset(ZoneOffset.UTC));
    }

    /** 남은 기간의 끝과 한 달 뒤를 한 문장에서 정한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO billing_pro_grants(id,user_id,starts_at,ends_at,reason,created_at)
            SELECT CAST(:id AS uuid), CAST(:userId AS uuid), base.starts_at, base.starts_at + interval '1 month',
                   CAST(:reason AS text), CAST(:now AS timestamptz)
            FROM (SELECT GREATEST(CAST(:now AS timestamptz),
                                  COALESCE((SELECT max(ends_at) FROM billing_pro_grants WHERE user_id=:userId),
                                           CAST(:now AS timestamptz))) AS starts_at) AS base
            """, nativeQuery = true)
    void insertMonth(UUID id, UUID userId, String reason, OffsetDateTime now);

    @Override
    @Query("select count(g) from BillingProGrantEntity g where g.userId = :userId and g.reason = :reason")
    int count(UUID userId, String reason);

    @Override
    @Query("""
            select count(g) from BillingProGrantEntity g
            where g.userId = :userId and g.reason = :reason and g.createdAt >= :since
            """)
    int countSince(UUID userId, String reason, Instant since);

    @Override
    @Query("select max(g.endsAt) from BillingProGrantEntity g where g.userId = :userId and g.endsAt > :now")
    Instant grantedUntil(UUID userId, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from BillingProGrantEntity g where g.userId = :userId")
    void deleteForWithdrawal(UUID userId);
}
