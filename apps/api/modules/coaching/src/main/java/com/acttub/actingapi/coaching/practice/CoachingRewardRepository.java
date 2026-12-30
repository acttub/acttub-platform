package com.acttub.actingapi.coaching.practice;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 보상형 광고로 받은 무료 코칭 1회의 장부(SOMA-1067). */
interface CoachingRewardRepository extends Repository<CoachingRewardEntity, String> {

    @Query("select count(r) from CoachingRewardEntity r where r.userId = :userId and r.createdAt >= :since")
    long grantedSince(UUID userId, Instant since);

    @Query("""
            select exists (select r.transactionId from CoachingRewardEntity r
                where r.transactionId = :transactionId or (r.userId = :userId and r.requestId = :requestId))
            """)
    boolean seen(String transactionId, UUID userId, UUID requestId);

    @Query("""
            select exists (select r.transactionId from CoachingRewardEntity r
                where r.userId = :userId and r.requestId = :requestId)
            """)
    boolean granted(UUID userId, UUID requestId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into CoachingRewardEntity(transactionId, userId, requestId, createdAt)
            values (:transactionId, :userId, :requestId, :now)
            on conflict do nothing
            """)
    int insert(String transactionId, UUID userId, UUID requestId, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from CoachingRewardEntity r where r.userId = :userId")
    void deleteOf(UUID userId);
}
