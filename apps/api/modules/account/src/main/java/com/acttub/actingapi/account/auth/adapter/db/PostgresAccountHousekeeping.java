package com.acttub.actingapi.account.auth.adapter.db;

import static com.acttub.actingapi.platform.persistence.NativeTuples.list;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.IdleGuests;
import com.acttub.actingapi.account.auth.app.RetentionPurge;
import com.acttub.actingapi.account.auth.app.StaleRefreshTokens;
import com.acttub.actingapi.account.auth.app.TransferredGuestActiveDays;
import com.acttub.actingapi.platform.schema.UserStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 매일 도는 계정 정리에서 {@code auth} 의 표를 읽고 고치는 일: 오래된 리프레시 토큰, 오래 쉰 게스트, 옮겨진 게스트의 접속일,
 * 탈퇴 3년 뒤의 신원 해시와 파기 시각 (account.login, account.guest, account.withdraw).
 *
 * <p>오래된 토큰 지우기만 자기 트랜잭션을 연다. 쉰 게스트는 읽기만 한다. 나머지는 부르는 쪽(이관, 3년 파기)의 트랜잭션에 참여한다.
 */
@Repository
class PostgresAccountHousekeeping implements StaleRefreshTokens, IdleGuests, TransferredGuestActiveDays, RetentionPurge {

    private final EntityManager entityManager;
    private final TransactionTemplate transaction;

    PostgresAccountHousekeeping(EntityManager entityManager, PlatformTransactionManager transactionManager) {
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * 한 문장으로 지운다. 회전된 옛 토큰은 새 토큰을 {@code replaced_by_id} 로 가리키는데, 새 토큰이 지울 때가 됐으면 그보다
     * 먼저 폐기된 옛 토큰도 지울 때가 됐다 — FK 는 문장 끝에서 본다.
     */
    @Override
    public int deleteStale(Instant before) {
        return transaction.execute(status -> entityManager.createQuery(
                        "delete from RefreshTokenEntity t where t.expiresAt < :before or t.revokedAt < :before")
                .setParameter("before", before)
                .executeUpdate());
    }

    @Override
    public List<UUID> find(Instant lastActiveBefore) {
        return list(entityManager.createNativeQuery("""
                SELECT users.id
                FROM users
                WHERE users.status='active'
                  AND EXISTS (SELECT 1 FROM user_identities
                              WHERE user_identities.user_id=users.id)
                  AND NOT EXISTS (SELECT 1 FROM user_identities
                                  WHERE user_identities.user_id=users.id
                                    AND user_identities.provider<>'guest')
                  AND GREATEST(
                        users.created_at,
                        COALESCE((SELECT max(issued_at) FROM refresh_tokens
                                  WHERE refresh_tokens.user_id=users.id),users.created_at),
                        COALESCE((SELECT max(created_at) FROM upload_intents
                                  WHERE upload_intents.user_id=users.id),users.created_at),
                        COALESCE((SELECT max(created_at) FROM scripts
                                  WHERE scripts.user_id=users.id),users.created_at),
                        COALESCE((SELECT max(updated_at) FROM reading_sessions
                                  WHERE reading_sessions.user_id=users.id),users.created_at),
                        COALESCE((SELECT max(updated_at) FROM reading_recordings
                                  WHERE reading_recordings.user_id=users.id),users.created_at),
                        COALESCE((SELECT max(updated_at) FROM line_memorization
                                  WHERE line_memorization.user_id=users.id),users.created_at)) < :cutoff
                ORDER BY users.created_at,users.id
                """, Tuple.class)
                .setParameter("cutoff", lastActiveBefore.atOffset(ZoneOffset.UTC))).stream()
                .map(row -> row.get("id", UUID.class))
                .toList();
    }

    @Override
    public void discard(UUID guestId) {
        entityManager.createQuery("delete from UserActiveDayEntity d where d.userId = :guestId")
                .setParameter("guestId", guestId)
                .executeUpdate();
    }

    @Override
    public List<UUID> lockExpired(Instant deactivatedBefore) {
        return entityManager.createQuery("""
                        select u.id
                        from UserEntity u
                        where u.status = :deactivated
                          and u.deactivatedAt < :cutoff
                          and u.retentionPurgedAt is null
                        order by u.deactivatedAt, u.id
                        """, UUID.class)
                .setParameter("deactivated", UserStatus.DEACTIVATED)
                .setParameter("cutoff", deactivatedBefore)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList();
    }

    @Override
    public void complete(UUID userId, Instant now) {
        entityManager.createQuery("delete from UserIdentityEntity i where i.userId = :userId and i.uidHash is not null")
                .setParameter("userId", userId)
                .executeUpdate();
        entityManager.createQuery("update UserEntity u set u.retentionPurgedAt = :now where u.id = :userId")
                .setParameter("now", now)
                .setParameter("userId", userId)
                .executeUpdate();
    }
}
