package com.acttub.actingapi.account.auth;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.UserStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.NoResultException;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 계정의 상태 변경은 이곳에서만 한다. 잠금은 호출자가 연 트랜잭션이 끝날 때 풀린다. */
interface PostgresAccountDeactivation extends Repository<UserEntity, UUID>, AccountRowLock {
    String STATUS = "select u.status from UserEntity u where u.id = :userId";

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(STATUS)
    UserStatus lock(UUID userId);

    @Override
    default boolean lockActive(UUID userId) {
        return lock(userId) == UserStatus.ACTIVE;
    }

    @Override
    default boolean lockRow(UUID userId) {
        return lock(userId) != null;
    }

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query(STATUS)
    UserStatus readLocked(UUID userId);

    @Override
    default boolean lockShared(UUID userId) {
        return readLocked(userId) != null;
    }

    default void deactivate(UUID userId, Instant now) {
        markDeactivated(userId, now, UserStatus.DEACTIVATED);
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserEntity u set u.status = :deactivated, u.deactivatedAt = :now, u.updatedAt = :now
            where u.id = :userId
            """)
    void markDeactivated(UUID userId, Instant now, UserStatus deactivated);

    /** 만 14세 미만으로 가입을 중단한 계정만 행까지 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserEntity u where u.id = :userId")
    void eraseRow(UUID userId);

    @Query("select u.deactivatedAt from UserEntity u where u.id = :userId")
    List<Instant> closedAt(UUID userId);

    /** 행 자체가 없는 경우와 아직 닫지 않은 행의 null을 구분한다. */
    default Instant deactivatedAt(UUID userId) {
        List<Instant> rows = closedAt(userId);
        if (rows.isEmpty()) {
            throw new NoResultException();
        }
        return rows.getFirst();
    }
}
