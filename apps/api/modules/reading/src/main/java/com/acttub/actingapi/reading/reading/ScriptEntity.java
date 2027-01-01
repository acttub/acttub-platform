package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.ScriptSource;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code scripts} — 배우가 등록한 대본 한 편 (reading.script, ADR-031).
 *
 * <p>원문은 뒤에 파서가 나아졌을 때 다시 나누기 위해 둔다. {@code request_id} 는 기기가 만든 요청 id 로
 * (user_id, request_id) 가 유일하고, 이관 충돌 때만 NULL 이 된다. {@code request_fingerprint} 는 생성 요청의
 * 지문이라 제목·배역 이름을 고쳐도 바뀌지 않는다.
 */
@Entity
@Table(name = "scripts")
class ScriptEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID userId;

    @Column(nullable = false)
    public String title;

    @Column(nullable = false)
    public String rawText;

    /** 정리한 원문의 해시({@code ScriptText.hash}) — 같은 사람의 같은 글을 알아본다. V33 앞 서버가 만든 행은 비어 있을 수 있다. */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(columnDefinition = "char(64)")
    private String rawHash;

    @Convert(converter = ScriptSource.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public ScriptSource source;

    public UUID requestId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, columnDefinition = "char(64)")
    public String requestFingerprint;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant updatedAt;

    protected ScriptEntity() {
    }

    ScriptEntity(
            UUID id, UUID userId, String title, String rawText, String rawHash, ScriptSource source, UUID requestId,
            String requestFingerprint) {
        super(id);
        this.userId = userId;
        this.title = title;
        this.rawText = rawText;
        this.rawHash = rawHash;
        this.source = source;
        this.requestId = requestId;
        this.requestFingerprint = requestFingerprint;
    }

}
