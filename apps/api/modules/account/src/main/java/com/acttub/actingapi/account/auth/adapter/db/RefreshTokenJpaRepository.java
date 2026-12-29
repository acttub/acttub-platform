package com.acttub.actingapi.account.auth.adapter.db;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.account.auth.schema.RefreshTokenEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface RefreshTokenJpaRepository extends JpaRepository<RefreshTokenEntity, UUID> {

    Optional<RefreshTokenEntity> findByTokenHash(String tokenHash);

    /** 판정과 교체가 이 잠금 안에서 난다. 방언 덕에 {@code FOR UPDATE} 로 나간다(apps/api/CONTRACT.md §5-2). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select token from RefreshTokenEntity token where token.tokenHash = :tokenHash")
    Optional<RefreshTokenEntity> findByTokenHashForUpdate(
            @Param("tokenHash") String tokenHash);

    /** 이미 바뀐 토큰의 다음 토큰을 같은 트랜잭션에서 잡는다. 잠그는 순서는 언제나 옛 토큰에서 새 토큰이다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select token from RefreshTokenEntity token where token.id = :id")
    Optional<RefreshTokenEntity> findByIdForUpdate(@Param("id") UUID id);

    /**
     * 이 토큰에서 이어진 마지막 토큰. 갱신을 거칠 때마다 한 칸씩 길어지므로 한 문장으로 따라간다. 30일 동안 1만 번 넘게 갱신하는
     * 앱은 없어, 그보다 멀면 찾지 않고 비운다.
     */
    @Query("""
            with chain as (
                select token.id as id, token.replacedById as nextId, 0 as hops
                from RefreshTokenEntity token
                where token.id = :id
                union all
                select token.id as id, token.replacedById as nextId, c.hops + 1 as hops
                from chain c
                join RefreshTokenEntity token on token.id = c.nextId
                where c.hops < 10000
            )
            select c.id from chain c where c.nextId is null
            """)
    Optional<UUID> findLastOfSession(@Param("id") UUID id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE RefreshTokenEntity token
            SET token.revokedAt = :now
            WHERE token.userId = :userId
              AND token.revokedAt IS NULL
            """)
    int revokeAllActiveByUserId(
            @Param("userId") UUID userId,
            @Param("now") Instant now);

    boolean existsByUserIdAndRevokedAtIsNull(UUID userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE RefreshTokenEntity token
            SET token.revokedAt = :now
            WHERE token.tokenHash = :tokenHash
              AND token.revokedAt IS NULL
            """)
    int revokeActiveByTokenHash(
            @Param("tokenHash") String tokenHash,
            @Param("now") Instant now);
}
