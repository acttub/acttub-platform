package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.CharacterAgeBand;
import com.acttub.actingapi.platform.schema.CharacterGender;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code script_characters} — 대본 안에서 대사를 말하는 인물 하나 (reading.script · reading.cast).
 *
 * <p>줄은 이름이 아니라 이 id 로 배역에 매달리므로 이름을 고쳐도 연결은 그대로다. {@code voice_preset} 은
 * 상대역 목소리(기기 프리셋 id)이고 NULL 이면 "자동"이다. {@code gender}·{@code age_band}(V42, SOMA-670)는 나누기 모델이
 * 대본에서 읽은 값이고 모르면 NULL 이다 — 자동 목소리가 이것으로 프리셋을 고른다. {@code member_ids}(V50, SOMA-709)는 함께 말하는 줄의
 * 묶음 배역이면 그 줄을 함께 말하는 배역들의 id 이고 보통 배역이면 NULL 이다. {@code unnamed}(V51, SOMA-597)는 원문에 배역 이름이 없어
 * 나누기 작업이 임시 이름(「화자」)을 붙인 독백 배역이면 참이고, 이름을 고치면 거짓이 된다.
 */
@Entity
@Table(name = "script_characters")
class ScriptCharacterEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID scriptId;

    @Column(nullable = false)
    public String name;

    @Column(nullable = false)
    public int sortOrder;

    public String voicePreset;

    @Convert(converter = CharacterGender.JpaConverter.class)
    public CharacterGender gender;

    @Convert(converter = CharacterAgeBand.JpaConverter.class)
    public CharacterAgeBand ageBand;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(columnDefinition = "uuid[]")
    public UUID[] memberIds;

    @Column(nullable = false)
    public boolean unnamed;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant updatedAt;

    protected ScriptCharacterEntity() {
    }

    ScriptCharacterEntity(UUID id, UUID scriptId, String name, int sortOrder, String voicePreset) {
        super(id);
        this.scriptId = scriptId;
        this.name = name;
        this.sortOrder = sortOrder;
        this.voicePreset = voicePreset;
    }

    ScriptCharacterEntity(UUID id, UUID scriptId, String name, int sortOrder, String voicePreset,
            CharacterGender gender, CharacterAgeBand ageBand) {
        this(id, scriptId, name, sortOrder, voicePreset);
        this.gender = gender;
        this.ageBand = ageBand;
    }

    /** @param memberIds 묶음 배역이면 함께 말하는 배역들의 id, 보통 배역이면 {@code null} */
    ScriptCharacterEntity(UUID id, UUID scriptId, String name, int sortOrder, String voicePreset,
            CharacterGender gender, CharacterAgeBand ageBand, UUID[] memberIds) {
        this(id, scriptId, name, sortOrder, voicePreset, gender, ageBand);
        this.memberIds = memberIds;
    }

    /** @param unnamed 원문에 배역 이름이 없어 임시 이름을 붙인 독백 배역인가 */
    ScriptCharacterEntity(UUID id, UUID scriptId, String name, int sortOrder, String voicePreset,
            CharacterGender gender, CharacterAgeBand ageBand, UUID[] memberIds, boolean unnamed) {
        this(id, scriptId, name, sortOrder, voicePreset, gender, ageBand, memberIds);
        this.unnamed = unnamed;
    }

}
