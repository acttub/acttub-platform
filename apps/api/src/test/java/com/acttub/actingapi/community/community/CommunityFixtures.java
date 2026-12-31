package com.acttub.actingapi.community.community;

import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 공통 매핑 시험에서 기능 안의 엔티티를 실제 저장 경로로 다룬다. */
public final class CommunityFixtures {
    private CommunityFixtures() { }

    public static void savePostImage(EntityManager entityManager, UUID userId) {
        new SimpleJpaRepository<CommunityPostImageEntity, UUID>(CommunityPostImageEntity.class, entityManager)
                .save(new CommunityPostImageEntity(UUID.randomUUID(), userId, "community/" + userId + ".jpg",
                        "image/jpeg", 1, java.time.Instant.now(), java.time.Instant.now().plusSeconds(60)));
    }
}
