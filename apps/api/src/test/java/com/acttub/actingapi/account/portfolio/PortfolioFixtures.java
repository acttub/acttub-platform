package com.acttub.actingapi.account.portfolio;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.PortfolioCreditKind;
import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 계정의 엔티티를 공개하지 않고 공통 매핑 시험에서 실제 저장 경로를 거친다. */
public final class PortfolioFixtures {
    private PortfolioFixtures() { }

    public static void persistPortfolio(EntityManager entityManager, UUID userId) {
        entityManager.persist(new PortfolioEntity(userId, "소개글"));
    }

    public static void saveCreditAndPhoto(EntityManager entityManager, UUID userId) {
        new SimpleJpaRepository<PortfolioCreditEntity, UUID>(PortfolioCreditEntity.class, entityManager)
                .save(new PortfolioCreditEntity(UUID.randomUUID(), userId, "작품", "역할", 2025,
                        PortfolioCreditKind.MUSICAL, 0));
        new SimpleJpaRepository<PortfolioPhotoEntity, UUID>(PortfolioPhotoEntity.class, entityManager)
                .save(new PortfolioPhotoEntity(UUID.randomUUID(), userId, "portfolio/" + userId + ".jpg", "image/jpeg", 1,
                        Instant.now().plusSeconds(60)));
    }
}
