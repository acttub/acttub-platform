package com.acttub.actingapi.community.challenge.adapter.db;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.community.challenge.app.PublicChallengeLines;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;

/** 트랜잭션을 열지 않는다 — 부르는 쪽의 것에 참여한다. 가려졌거나 지워진 챌린지는 빠진다. */
@Repository
class PostgresPublicChallengeLines implements PublicChallengeLines {

    private final EntityManager entityManager;

    PostgresPublicChallengeLines(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<UUID, Line> publicLines(Collection<UUID> challengeIds) {
        if (challengeIds.isEmpty()) {
            return Map.of();
        }
        List<Tuple> rows = entityManager.createNativeQuery("""
                SELECT id AS id, line AS line, work AS work, character AS character
                FROM challenges
                WHERE id IN (:ids) AND moderation = 'visible' AND deleted_at IS NULL
                """, Tuple.class)
                .setParameter("ids", challengeIds)
                .getResultList();
        Map<UUID, Line> result = new HashMap<>();
        for (Tuple row : rows) {
            UUID id = row.get("id", UUID.class);
            result.put(id, new Line(id, row.get("line", String.class), row.get("work", String.class),
                    row.get("character", String.class)));
        }
        return result;
    }
}
