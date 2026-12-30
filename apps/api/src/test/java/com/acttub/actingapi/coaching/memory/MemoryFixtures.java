package com.acttub.actingapi.coaching.memory;

import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 공통 매핑 시험에서 이 기능의 엔티티를 실제 저장 경로로 넣는다. */
public final class MemoryFixtures {
    private MemoryFixtures() { }

    public static void saveMemory(EntityManager manager, UUID userId) {
        new SimpleJpaRepository<ActorMemoryEntity, UUID>(ActorMemoryEntity.class, manager)
                .save(new ActorMemoryEntity(UUID.randomUUID(), userId, "wants", "원하는 것", "actor"));
    }
}
