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
 * {@code script_imports}(V33) — 대본 나누기 요청 하나 (reading.script 「대본 나누기」).
 *
 * <p>(user_id, request_id) 가 유일하다. {@code failed} 로 생겨, 끝나면 {@code script_id} 나 {@code failure} 가운데 하나만 차고 {@code raw_text} 는
 * 비운다. {@code job_id} 는 뒤에서 도는 나누기 작업(`ai_jobs`)이고 서버가 바로 대본을 만든 요청(예시·다시 쓰기)은 비어 있다.
 * {@code source}·{@code failure} 는 DB 값이자 API 값이라 문자열 그대로 둔다(허용 값은 DB 의 CHECK 가 지킨다).
 */
@Entity
@Table(name = "script_imports")
class ScriptImportEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    private UUID userId;

    @Column(nullable = false)
    private UUID requestId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, columnDefinition = "char(64)")
    private String requestFingerprint;

    private String title;

    @Column(nullable = false)
    private String source;

    @Column(nullable = false)
    private String rawText;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, columnDefinition = "char(64)")
    private String rawHash;

    private UUID jobId;

    private UUID scriptId;

    private String failure;

    @Column(nullable = false)
    private boolean skipScriptCheck;

    private UUID uploadId;

    @Column(nullable = false)
    private int doneLines;

    @Column(nullable = false)
    private int totalLines;

    @Column(nullable = false)
    private int progressPercent;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;

    protected ScriptImportEntity() {
    }

    ScriptImportEntity(
            UUID id, UUID userId, UUID requestId, String requestFingerprint, String title, String source, String rawText,
            String rawHash) {
        super(id);
        this.userId = userId;
        this.requestId = requestId;
        this.requestFingerprint = requestFingerprint;
        this.title = title;
        this.source = source;
        this.rawText = rawText;
        this.rawHash = rawHash;
    }
}
