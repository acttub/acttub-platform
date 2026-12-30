package com.acttub.actingapi.coaching.feedback;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 공통 매핑 시험에서 이 기능의 엔티티를 실제 저장 경로로 넣는다. */
public final class FeedbackFixtures {
    private FeedbackFixtures() { }

    public static void saveFeedback(EntityManager manager, UUID userId) {
        new SimpleJpaRepository<PracticeFeedbackEntity, UUID>(PracticeFeedbackEntity.class, manager)
                .save(new PracticeFeedbackEntity(UUID.randomUUID(), userId, "coach", "leave",
                        UUID.randomUUID(), Instant.now()));
    }
}
