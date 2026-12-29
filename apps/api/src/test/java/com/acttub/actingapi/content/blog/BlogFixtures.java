package com.acttub.actingapi.content.blog;

import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 공통 매핑 시험에서 기능 안의 엔티티를 실제 저장 경로로 다룬다. */
public final class BlogFixtures {
    private BlogFixtures() { }

    public static void savePost(EntityManager entityManager, UUID userId) {
        new SimpleJpaRepository<BlogPostEntity, UUID>(BlogPostEntity.class, entityManager)
                .save(new BlogPostEntity(UUID.randomUUID(), "save-" + userId, "제목", "요약", "news", "본문", null, "none",
                        "draft", null, java.time.Instant.now(), java.time.Instant.now()));
    }
}
