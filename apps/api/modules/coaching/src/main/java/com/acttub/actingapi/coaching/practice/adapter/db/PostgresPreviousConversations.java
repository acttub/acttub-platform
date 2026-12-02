package com.acttub.actingapi.coaching.practice.adapter.db;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.coaching.practice.app.PracticeViews.PreviousConversation;
import com.acttub.actingapi.coaching.practice.app.PreviousConversations;
import com.acttub.actingapi.platform.persistence.NativeTuples;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;

/**
 * 옛 연습의 앞선 대화({@code practices.previous_conversations}, V109)를 읽는다. 상태는 늘 {@code closed} 로 낸다 — 답·이어
 * 하기는 대화 표만 보므로 앞선 대화에는 이어 말할 수 없다(specs/practice 「0.1.0 스키마 전환」).
 */
@Repository
class PostgresPreviousConversations implements PreviousConversations {

    private final EntityManager entityManager;

    PostgresPreviousConversations(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public List<PreviousConversation> of(UUID userId, UUID practiceId) {
        return NativeTuples.list(entityManager.createNativeQuery("""
                SELECT CAST(e->>'id' AS uuid) AS id,'closed' AS status,CAST(e->>'created_at' AS timestamptz) AS created_at
                FROM practices p
                CROSS JOIN LATERAL jsonb_array_elements(p.previous_conversations) e
                WHERE p.id=:practiceId
                  AND p.user_id=:userId
                ORDER BY created_at DESC,id DESC
                """, Tuple.class)
                .setParameter("practiceId", practiceId)
                .setParameter("userId", userId)).stream()
                .map(row -> new PreviousConversation(
                        row.get("id", UUID.class),
                        row.get("status", String.class),
                        row.get("created_at", Instant.class)))
                .toList();
    }
}
