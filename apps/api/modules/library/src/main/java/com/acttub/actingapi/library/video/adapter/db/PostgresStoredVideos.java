package com.acttub.actingapi.library.video.adapter.db;

import java.util.List;

import com.acttub.actingapi.integration.storage.StoredVideos;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 보관함 영상의 파일. 검증값은 영상을 확정한 예약({@code upload_intents})에 있다. */
@Repository
class PostgresStoredVideos implements StoredVideos {
    private final EntityManager entityManager;

    PostgresStoredVideos(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public List<String> videoKeys() {
        return entityManager.createQuery(
                "select v.objectKey from VideoEntity v where v.purgedAt is null order by v.id", String.class).getResultList();
    }

    @Override
    @Transactional
    public void expect(String objectKey, String etag) {
        entityManager.createNativeQuery("""
                        UPDATE upload_intents SET etag=:etag
                        WHERE status='finalized' AND video_id IN (SELECT id FROM videos WHERE object_key=:objectKey)
                        """)
                .setParameter("etag", etag)
                .setParameter("objectKey", objectKey)
                .executeUpdate();
    }
}
