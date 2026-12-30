package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code reading_pronunciation_reports}(V49) — 리딩 회차 하나의 발음 보고서이자 채점 작업 (SOMA-606).
 *
 * <p>회차마다 한 행이다({@code reading_session_id} 유일). {@code status} 는 queued·running·done·skipped·failed 이고 DB 값이자
 * API 값이라 문자열 그대로 둔다. 워커가 집으면 {@code lease_token}·{@code lease_until} 이 차고 닫으면 비운다. {@code result} 는
 * jsonb 를 글 그대로 읽고 쓴다 — 보고서 JSON 은 서비스가 만든다. id 는 앱이 만든다(DB 기본값도 있지만 쓰지 않는다).
 */
@Entity
@Table(name = "reading_pronunciation_reports")
class ReadingPronunciationReportEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID readingSessionId;

    @Column(nullable = false)
    private UUID userId;

    @Column(nullable = false)
    public String status;

    @Column(nullable = false)
    public int attemptCount;

    private UUID leaseToken;

    private Instant leaseUntil;

    private String modelVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    public String result;

    private String failure;

    /** 채점 서비스에 보낼 줄 가운데 끝낸 줄 수(V101, SOMA-1171). 집을 때 비운다. */
    private Integer progressDone;

    /** 채점 서비스에 보낼 줄 수(V101). */
    private Integer progressTotal;

    /** 채점 서비스나 저장소가 멈춰 되돌린 횟수(V151). */
    @Column(nullable = false)
    private int releaseCount;

    /** 이 시각 전에는 다시 집지 않는다(V151). 비면 바로 집는다. */
    private Instant retryAt;

    /** 닫기 전까지 채점한 줄(V151). 끊긴 뒤 여기서 잇는다. 닫으면 비운다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String lineScores;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;

    protected ReadingPronunciationReportEntity() {
    }

    ReadingPronunciationReportEntity(UUID id, UUID readingSessionId, UUID userId, String status) {
        super(id);
        this.readingSessionId = readingSessionId;
        this.userId = userId;
        this.status = status;
    }

}
