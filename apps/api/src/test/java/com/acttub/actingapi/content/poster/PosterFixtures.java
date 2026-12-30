package com.acttub.actingapi.content.poster;

import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 공통 매핑 시험에서 기능 안의 엔티티를 실제 저장 경로로 다룬다. */
public final class PosterFixtures {
    private PosterFixtures() { }

    public static void savePoster(EntityManager entityManager, UUID userId) {
        new SimpleJpaRepository<AppPosterEntity, UUID>(AppPosterEntity.class, entityManager)
                .save(new AppPosterEntity(UUID.randomUUID(), "save-" + userId, new String[]{"ios"}, "제목",
                        java.time.Instant.now()));
    }
}
