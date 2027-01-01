package com.acttub.actingapi.coaching.analysis;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import tools.jackson.databind.JsonNode;

/** 분석에 필요한 영상과 회차를 읽고 결과를 저장한다. 작업과 계정의 잠금은 호출자가 관리한다. */
interface AnalysisJpaRepository extends Repository<AnalysisEntity, UUID> {

    /** 회차에 기록이 이미 있으면 덮지 않는다({@code uq_analyses_practice}) — 완료 뒤 불변이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into AnalysisEntity (id, practiceId, format, status, model, record, createdAt, completedAt)
            values (:id, :practiceId, :format, :status, :model, :record, :now, :now)
            on conflict (practiceId) do nothing
            """)
    int insertUnlessRecorded(UUID id, UUID practiceId, String format, String status, String model, JsonNode record,
            Instant now);

    record Input(UUID userId, UUID practiceId, String objectKey, String contentType, Integer durationMs,
            String situation, String characterContext, String goal, String blockageKind, String blockageDetail,
            String experienceVersion, Boolean faceMosaic, String etag) {

        AnalysisContext context(UUID jobId) {
            return new AnalysisContext(jobId, practiceId, objectKey, contentType, etag, durationMs,
                    situation, characterContext, goal, blockageKind, blockageDetail, experienceVersion,
                    userId, Boolean.TRUE.equals(faceMosaic));
        }
    }

    @NativeQuery("""
            SELECT j.user_id,p.id AS practice_id,v.object_key,v.content_type,v.duration_ms,
                   p.situation,p.character_context,p.goal,p.blockage_kind,p.blockage_detail,
                   p.experience_version,p.face_mosaic,
                   (SELECT etag FROM upload_intents u WHERE u.video_id=v.id ORDER BY finalized_at DESC LIMIT 1) AS etag
            FROM ai_jobs j
            JOIN practices p ON p.id=j.target_id
            JOIN videos v ON v.id=p.video_id
            WHERE j.id=:jobId
              AND j.kind='analyze'
            """)
    Input input(UUID jobId);

    record Target(UUID practiceId, UUID videoId) { }

    @NativeQuery("""
            SELECT p.id AS practice_id,p.video_id
            FROM ai_jobs j
            JOIN practices p ON p.id=j.target_id
            WHERE j.id=:jobId
            FOR UPDATE OF p
            """)
    Target lockPractice(UUID jobId);

    @NativeQuery("""
            SELECT p.user_id FROM ai_jobs j JOIN practices p ON p.id=j.target_id WHERE j.id=:jobId
            """)
    UUID currentOwner(UUID jobId);
}
