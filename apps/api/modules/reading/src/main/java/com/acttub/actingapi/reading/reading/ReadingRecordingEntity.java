package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.TranscriptSource;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code reading_recordings} — 내 대사 줄 하나 = 파일 하나 (reading.recording).
 *
 * <p>{@code user_id} 는 현재 소유자다(이관 때 회차와 함께 바뀌고 탈퇴 보관 때 유지). 탈퇴 보관을 위해 회차·줄
 * 연결은 NULL 허용이고 보관 행은 일반 API 에 보이지 않는다. 같은 줄을 다시 말하면 더 큰 {@code attempt_no} 가
 * 이전 것을 대체하고, 객체 키는 요청마다 달라 재사용하지 않는다.
 */
@Entity
@Table(name = "reading_recordings")
class ReadingRecordingEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID userId;

    public UUID readingSessionId;

    public UUID lineId;

    @Column(nullable = false)
    public UUID requestId;

    @Column(nullable = false)
    public int attemptNo;

    @Column(nullable = false)
    public String objectKey;

    @Column(nullable = false)
    public String contentType;

    @Column(nullable = false)
    public long byteSize;

    @Column(nullable = false)
    public int durationMs;

    public String transcript;

    @Convert(converter = TranscriptSource.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public TranscriptSource transcriptSource;

    public Boolean matched;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant updatedAt;

    protected ReadingRecordingEntity() {
    }

    ReadingRecordingEntity(
            UUID id, UUID userId, UUID readingSessionId, UUID lineId, UUID requestId, int attemptNo,
            String objectKey, String contentType, long byteSize, int durationMs, String transcript,
            TranscriptSource transcriptSource, Boolean matched) {
        super(id);
        this.userId = userId;
        this.readingSessionId = readingSessionId;
        this.lineId = lineId;
        this.requestId = requestId;
        this.attemptNo = attemptNo;
        this.objectKey = objectKey;
        this.contentType = contentType;
        this.byteSize = byteSize;
        this.durationMs = durationMs;
        this.transcript = transcript;
        this.transcriptSource = transcriptSource;
        this.matched = matched;
    }

}
