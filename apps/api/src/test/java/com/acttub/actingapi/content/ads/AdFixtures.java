package com.acttub.actingapi.content.ads;

import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 공통 매핑 시험에서 기능 안의 엔티티를 실제 저장 경로로 다룬다. */
public final class AdFixtures {
    private AdFixtures() { }

    public static void saveAdAndEvents(EntityManager entityManager, UUID userId) {
        UUID adId = UUID.randomUUID();
        new SimpleJpaRepository<AdEntity, UUID>(AdEntity.class, entityManager)
                .save(new AdEntity(adId, "direct", "active", new String[]{"home_top"}, "all", 0, "광고주", null, null, null, null,
                        null, "https://example.com", null, 100, null, null, java.time.Instant.now()));
        entityManager.flush();
        new SimpleJpaRepository<AdEventEntity, UUID>(AdEventEntity.class, entityManager)
                .save(new AdEventEntity(UUID.randomUUID(), adId, userId, "home_top", "click", java.time.LocalDate.now(),
                        java.time.Instant.now()));
        new SimpleJpaRepository<AdServeEntity, UUID>(AdServeEntity.class, entityManager)
                .save(new AdServeEntity(UUID.randomUUID(), userId, java.time.Instant.now()));
    }
}
