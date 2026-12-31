package com.acttub.actingapi.library.video;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

/** 다른 기능의 통합 시험에서도 보관함 저장소와 엔티티를 패키지 안에 둔다. */
public final class VideoFixtures {
    private VideoFixtures() { }

    /** 창구 타입만 감싸면 실제 저장소가 필요한 빈을 만들 수 없다. 저장소 전체를 감싼다. */
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @MockitoSpyBean(types = VideoRepository.class)
    public @interface SpyRepository { }

    public static void saveVideo(EntityManager manager, UUID videoId, UUID userId) {
        new SimpleJpaRepository<VideoEntity, UUID>(VideoEntity.class, manager)
                .save(new VideoEntity(videoId, userId, "videos/" + userId + ".mp4", "video/mp4", 1, 1));
    }

    public static void saveTranscript(EntityManager manager, UUID videoId, JsonNode segments) {
        new SimpleJpaRepository<VideoTranscriptEntity, UUID>(VideoTranscriptEntity.class, manager)
                .save(new VideoTranscriptEntity(UUID.randomUUID(), videoId, "ready", "stt", segments, Instant.now()));
    }
}
