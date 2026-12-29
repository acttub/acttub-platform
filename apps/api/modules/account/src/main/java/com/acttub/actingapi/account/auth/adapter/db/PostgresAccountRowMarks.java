package com.acttub.actingapi.account.auth.adapter.db;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AgeConfirmation;
import com.acttub.actingapi.account.auth.app.MemoryEpoch;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 계정 행({@code users})에 얹힌 다른 기능의 칸 둘: 나이 확인(consent), 배우 기억의 세대(memory). 뜻은 그 기능의 것이고 행을 고치는 것은 여기다(ADR-040).
 */
@Repository
class PostgresAccountRowMarks implements AgeConfirmation, MemoryEpoch {

    private final EntityManager entityManager;
    private final TransactionTemplate transaction;

    PostgresAccountRowMarks(EntityManager entityManager, PlatformTransactionManager transactionManager) {
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public boolean confirmed(UUID userId) {
        return !entityManager.createQuery(
                        "select u.id from UserEntity u where u.id = :userId and u.ageConfirmedAt is not null", UUID.class)
                .setParameter("userId", userId)
                .getResultList()
                .isEmpty();
    }

    @Override
    public void confirm(UUID userId, Instant now) {
        transaction.executeWithoutResult(status -> entityManager.createQuery("""
                        update UserEntity u
                        set u.ageConfirmedAt = :now, u.updatedAt = :now
                        where u.id = :userId and u.ageConfirmedAt is null
                        """)
                .setParameter("now", now)
                .setParameter("userId", userId)
                .executeUpdate());
    }

    @Override
    public void bump(UUID userId) {
        entityManager.createQuery("""
                        update UserEntity u
                        set u.memoryEpoch = u.memoryEpoch + 1, u.updatedAt = instant
                        where u.id = :userId
                        """)
                .setParameter("userId", userId)
                .executeUpdate();
    }
}
