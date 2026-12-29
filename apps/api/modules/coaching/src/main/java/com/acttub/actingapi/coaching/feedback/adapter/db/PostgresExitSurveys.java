package com.acttub.actingapi.coaching.feedback.adapter.db;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.account.transfer.app.ExitSurveyOwnership;
import com.acttub.actingapi.coaching.feedback.app.ExitSurveyContacts;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 전에 받은 이탈 설문 — {@code practice_feedback} (V14). 연락처 비우기와 이관만 남았다. */
@Repository
class PostgresExitSurveys implements ExitSurveyContacts, ExitSurveyOwnership {

    private final EntityManager entityManager;
    private final TransactionTemplate transaction;

    PostgresExitSurveys(EntityManager entityManager, PlatformTransactionManager transactionManager) {
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public int purgeExpired(Instant now) {
        return transaction.execute(tx -> entityManager.createQuery("""
                update PracticeFeedbackEntity f
                set f.contactEmail = null, f.contactPhone = null, f.updatedAt = :now
                where f.createdAt < :cutoff
                  and (f.contactEmail is not null or f.contactPhone is not null)
                """)
                .setParameter("now", now)
                .setParameter("cutoff", now.minus(RETENTION))
                .executeUpdate());
    }

    /** 트랜잭션을 열지 않는다 — 부르는 쪽(이관)의 것에 참여한다. */
    @Override
    public void reassign(UUID from, UUID to) {
        entityManager.createQuery("""
                update PracticeFeedbackEntity f set f.userId = :to, f.updatedAt = instant where f.userId = :from
                """)
                .setParameter("to", to)
                .setParameter("from", from)
                .executeUpdate();
    }
}
