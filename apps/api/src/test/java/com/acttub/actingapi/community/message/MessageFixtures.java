package com.acttub.actingapi.community.message;

import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 공통 매핑 시험에서 기능 안의 엔티티를 실제 저장 경로로 다룬다. */
public final class MessageFixtures {
    private MessageFixtures() { }

    public static void saveMessages(EntityManager entityManager, UUID userId, UUID partnerId, UUID directConversationId) {
        new SimpleJpaRepository<DirectConversationEntity, UUID>(DirectConversationEntity.class, entityManager)
                .save(new DirectConversationEntity(directConversationId, userId, partnerId, null, java.time.Instant.now()));
        entityManager.flush();
        new SimpleJpaRepository<DirectMessageEntity, UUID>(DirectMessageEntity.class, entityManager)
                .save(new DirectMessageEntity(UUID.randomUUID(), directConversationId, userId, "안녕하세요", UUID.randomUUID(),
                        "e".repeat(64), java.time.Instant.now()));
    }
}
