package com.acttub.actingapi.coaching.practice;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 공통 매핑 시험에서 이 기능의 엔티티를 실제 저장 경로로 넣는다. */
public final class PracticeFixtures {
    private PracticeFixtures() { }

    public static void savePractice(EntityManager manager, UUID id, UUID userId) {
        new SimpleJpaRepository<PracticeEntity, UUID>(PracticeEntity.class, manager)
                .save(practice(id, userId, "three_layers_v1"));
    }

    public static void persistLegacyPractice(EntityManager manager, UUID id, UUID userId) {
        manager.persist(practice(id, userId, "legacy"));
    }

    private static PracticeEntity practice(UUID id, UUID userId, String version) {
        return new PracticeEntity(id, userId, "conversing", version, "분석", "캐릭터 분석", Instant.now());
    }

    public static void saveDeletionMark(EntityManager manager, UUID userId) {
        new SimpleJpaRepository<PracticeDeletionMarkEntity, UUID>(PracticeDeletionMarkEntity.class, manager)
                .save(new PracticeDeletionMarkEntity(UUID.randomUUID(), userId, Instant.now(), false, Instant.now()));
    }
}
