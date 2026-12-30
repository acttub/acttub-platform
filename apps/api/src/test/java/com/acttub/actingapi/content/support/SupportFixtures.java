package com.acttub.actingapi.content.support;

import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 공통 매핑 시험에서 기능 안의 엔티티를 실제 저장 경로로 다룬다. */
public final class SupportFixtures {
    private SupportFixtures() { }

    public static void saveInquiry(EntityManager entityManager, UUID userId) {
        new SimpleJpaRepository<SupportInquiryEntity, UUID>(SupportInquiryEntity.class, entityManager)
                .save(new SupportInquiryEntity(UUID.randomUUID(), "bug", "a@example.test", "문의 본문입니다",
                        userId, null, "open", java.time.Instant.now()));
    }
}
