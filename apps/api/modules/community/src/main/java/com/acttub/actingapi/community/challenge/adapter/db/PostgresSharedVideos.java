package com.acttub.actingapi.community.challenge.adapter.db;

import java.util.Arrays;
import java.util.List;

import com.acttub.actingapi.integration.storage.StoredVideos;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

/**
 * 참여작의 공유 영상. 원본에서 만들 때 원본의 촬영 위치가 옮겨 온 옛 파일이 있다. 얼굴을 가린 사본에는 옮겨 오지 않는다. 함께 적힌 미리보기 그림은
 * 서버가 새로 그린 것이라 뺀다.
 */
@Repository
class PostgresSharedVideos implements StoredVideos {
    private final EntityManager entityManager;

    PostgresSharedVideos(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public List<String> videoKeys() {
        return entityManager.createQuery("select e.shareFrameKeys from ChallengeEntryEntity e order by e.id", String[].class)
                .getResultList().stream().flatMap(Arrays::stream).filter(key -> key.endsWith(".mp4")).toList();
    }
}
