package com.acttub.actingapi.account.auth;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 오래 쉰 게스트와 접속일, 탈퇴 3년 뒤 파기. 쓰기와 잠금은 이관·파기가 연 트랜잭션에 참여한다. */
interface PostgresAccountHousekeeping extends Repository<UserEntity, UUID>, IdleGuests, TransferredGuestActiveDays, RetentionPurge {
    @Override
    default List<UUID> find(Instant lastActiveBefore) {
        return List.copyOf(idleBefore(lastActiveBefore.atOffset(ZoneOffset.UTC)));
    }

    @NativeQuery("""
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
            """)
    List<UUID> idleBefore(OffsetDateTime cutoff);

    @Override
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserActiveDayEntity d where d.userId = :guestId")
    void discard(UUID guestId);

    @Override
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select u.id from UserEntity u
            where u.status = DEACTIVATED and u.deactivatedAt < :deactivatedBefore and u.retentionPurgedAt is null
            order by u.deactivatedAt, u.id
            """)
    List<UUID> lockExpired(Instant deactivatedBefore);

    @Override
    default void complete(UUID userId, Instant now) {
        deleteIdentityHashes(userId);
        markPurged(userId, now);
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserIdentityEntity i where i.userId = :userId and i.uidHash is not null")
    void deleteIdentityHashes(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update UserEntity u set u.retentionPurgedAt = :now where u.id = :userId")
    void markPurged(UUID userId, Instant now);
}
