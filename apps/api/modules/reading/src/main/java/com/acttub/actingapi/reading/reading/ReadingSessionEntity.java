package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.ReadingAdvance;
import com.acttub.actingapi.platform.schema.ReadingMode;
import com.acttub.actingapi.platform.schema.ReadingSessionStatus;
import tools.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code reading_sessions} — 리딩 회차 (reading.cast · reading.session).
 *
 * <p>속성(내 배역·방식·구간·넘김·녹음)은 시작할 때 정하고 뒤에 바꾸지 않는다. {@code current_line_id} 는 다음에
 * 할 대사 줄이고 completed 면 NULL 이다. {@code progress_seq} 는 기기가 1씩 늘리는 순번이라 서버는 저장된 값보다
 * 큰 요청만 반영한다. {@code line_results} 는 줄마다 하나인 {@code {line_id, outcome, misses}} 배열이고
 * {@code line_said} 는 서버가 원문과 비교한 줄의 말한 것({@code {line_id: 말한 것}})이다. 한 대본에 진행 중 회차가
 * 여럿일 수 있다.
 */
@Entity
@Table(name = "reading_sessions")
class ReadingSessionEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID scriptId;

    @Column(nullable = false)
    public UUID userId;

    public UUID requestId;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, columnDefinition = "uuid[]")
    public UUID[] myCharacterIds;

    @Convert(converter = ReadingMode.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public ReadingMode mode;

    @Column(nullable = false)
    public UUID startLineId;

    @Column(nullable = false)
    public UUID endLineId;

    @Convert(converter = ReadingAdvance.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public ReadingAdvance advance;

    @Column(nullable = false)
    public boolean record;

    @Convert(converter = ReadingSessionStatus.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public ReadingSessionStatus status;

    public UUID currentLineId;

    @Column(nullable = false)
    public int elapsedSeconds;

    @Column(nullable = false)
    public long progressSeq;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    public JsonNode lineResults;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, insertable = false, updatable = false, columnDefinition = "jsonb")
    public JsonNode lineSaid;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant startedAt;

    public Instant endedAt;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant updatedAt;

    protected ReadingSessionEntity() {
    }

    ReadingSessionEntity(
            UUID id, UUID scriptId, UUID userId, UUID requestId, UUID[] myCharacterIds, ReadingMode mode,
            UUID startLineId, UUID endLineId, ReadingAdvance advance, boolean record, ReadingSessionStatus status,
            UUID currentLineId, JsonNode lineResults) {
        super(id);
        this.scriptId = scriptId;
        this.userId = userId;
        this.requestId = requestId;
        this.myCharacterIds = myCharacterIds;
        this.mode = mode;
        this.startLineId = startLineId;
        this.endLineId = endLineId;
        this.advance = advance;
        this.record = record;
        this.status = status;
        this.currentLineId = currentLineId;
        this.lineResults = lineResults;
    }

}
