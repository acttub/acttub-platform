package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.ScriptLineKind;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code script_lines} — 대본을 순서대로 나눈 한 줄 (reading.script).
 *
 * <p>대사만 {@code character_id} 를 갖고 지문·장면은 NULL 이다. 녹음·암기 상태가 이 id 를 가리킨다 — 저장 뒤
 * 줄을 고치거나 지우고 나누고 더해도 남은 줄의 id 는 그대로다. "대사 번호"는 저장하지 않고 {@code ordinal} 순서에서 센다.
 */
@Entity
@Table(name = "script_lines")
class ScriptLineEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID scriptId;

    @Column(nullable = false)
    public int ordinal;

    @Convert(converter = ScriptLineKind.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public ScriptLineKind kind;

    public UUID characterId;

    @Column(nullable = false)
    public String text;
    public String lang;
    public String speech;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant createdAt;

    protected ScriptLineEntity() {
    }

    ScriptLineEntity(UUID id, UUID scriptId, int ordinal, ScriptLineKind kind, UUID characterId, String text) {
        super(id);
        this.scriptId = scriptId;
        this.ordinal = ordinal;
        this.kind = kind;
        this.characterId = characterId;
        this.text = text;
    }

    /** 줄별 말과 소리 낼 글을 함께 (SOMA-751). */
    ScriptLineEntity(UUID id, UUID scriptId, int ordinal, ScriptLineKind kind, UUID characterId, String text, String lang,
            String speech) {
        this(id, scriptId, ordinal, kind, characterId, text);
        this.lang = lang;
        this.speech = speech;
    }

}
