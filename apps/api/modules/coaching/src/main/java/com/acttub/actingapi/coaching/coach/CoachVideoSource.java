package com.acttub.actingapi.coaching.coach;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 코치가 볼 수 있는 본인 회차의 원본 영상을 찾는다. */
interface CoachVideoSource extends Repository<CoachConversationEntity, UUID> {
    /**
     * @param faceMosaic 얼굴 가리기를 켠 회차(practice.start). 코치는 원본이 아니라 얼굴을 가린 사본을 모델에 올리고,
     *                   사본을 만들 수 없으면 원본으로 돌아가지 않는다
     */
    record Video(String objectKey, String mimeType, String etag, boolean faceMosaic) {
        /** 얼굴 가리기가 없던 때의 모양. */
        public Video(String objectKey, String mimeType, String etag) {
            this(objectKey, mimeType, etag, false);
        }
    }

    record Source(UUID userId, Boolean faceMosaic, String objectKey, String contentType, Instant purgedAt, String etag) { }

    @NativeQuery("""
            SELECT p.user_id,p.face_mosaic,v.object_key,v.content_type,v.purged_at,
                   (SELECT u.etag FROM upload_intents u WHERE u.video_id=v.id
                    ORDER BY u.finalized_at DESC LIMIT 1) AS etag
            FROM practices p LEFT JOIN videos v ON v.id=p.video_id AND v.user_id=p.user_id
            WHERE p.id=:practice
            """)
    Source source(UUID practice);

    @Transactional(readOnly = true)
    default Video find(UUID userId, UUID practiceSessionId) {
        Source row = source(practiceSessionId);
        if (row == null || !userId.equals(row.userId()) || row.objectKey() == null || row.purgedAt() != null) return null;
        return new Video(row.objectKey(), row.contentType(), row.etag(), Boolean.TRUE.equals(row.faceMosaic()));
    }
}
