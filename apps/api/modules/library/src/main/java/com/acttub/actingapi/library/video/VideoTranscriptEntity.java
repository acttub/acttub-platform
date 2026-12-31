package com.acttub.actingapi.library.video;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;

/**
 * {@code video_transcripts}(V14) — 영상 하나의 받아쓰기 묶음. 영상당 하나({@code uq_video_transcripts_video})이고 같은 영상의 다음
 * 회차가 다시 쓴다. 분석한 받아쓰기는 한 번만 적고 영상을 지우거나 파기할 때 함께 지운다.
 */
@Entity
@Table(name = "video_transcripts")
class VideoTranscriptEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    private UUID videoId;

    @Column(nullable = false)
    private String status;

    private String source;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private JsonNode segments;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;

    private Instant completedAt;

    protected VideoTranscriptEntity() {
    }

    VideoTranscriptEntity(UUID id, UUID videoId, String status, String source, JsonNode segments,
            Instant completedAt) {
        super(id);
        this.videoId = videoId;
        this.status = status;
        this.source = source;
        this.segments = segments;
        this.completedAt = completedAt;
    }
}
