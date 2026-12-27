package com.acttub.actingapi.reading.reading;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.CharacterAgeBand;
import com.acttub.actingapi.platform.schema.CharacterGender;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.Repository;

/** {@code script_characters} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). */
interface ScriptCharacterJpaRepository extends Repository<ScriptCharacterEntity, UUID> {

    /** 대본 상세의 배역 한 줄. 대사 수는 그 배역의 줄과 그 배역이 든 묶음 배역의 줄을 함께 센다. */
    record Profile(UUID id, String name, int sortOrder, String voicePreset, CharacterGender gender, CharacterAgeBand ageBand,
            UUID[] memberIds, Boolean unnamed, long dialogueCount) {
    }

    @Query("""
            select new com.acttub.actingapi.reading.reading.ScriptCharacterJpaRepository$Profile(
                   c.id, c.name, c.sortOrder, c.voicePreset, c.gender,
                   c.ageBand, c.memberIds, c.unnamed,
                   (select count(*) from ScriptLineEntity l join ScriptCharacterEntity lc on lc.id = l.characterId
                    where l.scriptId = c.scriptId and lc.scriptId = c.scriptId
                      and (lc.id = c.id or array_contains(lc.memberIds, c.id))))
            from ScriptCharacterEntity c
            where c.scriptId = :scriptId
            order by c.sortOrder
            """)
    List<Profile> profiles(UUID scriptId);

    /** 배역의 이름, 배역 순서. */
    record Named(UUID id, String name, int sortOrder) {
    }

    @Query("""
            select new com.acttub.actingapi.reading.reading.ScriptCharacterJpaRepository$Named(c.id, c.name, c.sortOrder)
            from ScriptCharacterEntity c where c.scriptId = :scriptId order by c.sortOrder
            """)
    List<Named> names(UUID scriptId);

    @Query("select c.id from ScriptCharacterEntity c where c.id = :characterId and c.scriptId = :scriptId")
    Optional<UUID> inScript(UUID characterId, UUID scriptId);

    /**
     * 이름과 목소리를 고친다. 이름이 {@code null} 이면 그대로 두고, 이름을 주면 이름 없는 배역 표시를 내린다. 목소리는
     * {@code voiceSet} 일 때만 넘긴 값으로 바꾼다({@code null} 이면 비운다).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptCharacterEntity c
            set c.name = coalesce(:name, c.name),
                c.unnamed = case when c.unnamed = true and :name is null then true else false end,
                c.voicePreset = case when :voiceSet = true then :voicePreset else c.voicePreset end,
                c.updatedAt = instant
            where c.id = :id and c.scriptId = :scriptId
            """)
    int patch(UUID id, UUID scriptId, String name, boolean voiceSet, String voicePreset);

    /** 모르던 성별·나이대만 채운다. 이미 아는 칸은 그대로다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptCharacterEntity c
            set c.gender = coalesce(c.gender, :gender), c.ageBand = coalesce(c.ageBand, :ageBand), c.updatedAt = instant
            where c.id = :id
            """)
    int fillTraits(UUID id, CharacterGender gender, CharacterAgeBand ageBand);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ScriptCharacterEntity c where c.scriptId = :scriptId")
    int deleteOfScript(UUID scriptId);

    /** 배역의 목소리를 정하는 칸과, 묶음 배역이면 그 멤버. */
    record Voice(UUID id, String voicePreset, CharacterGender gender, UUID[] memberIds) {
    }

    @Query("""
            select new com.acttub.actingapi.reading.reading.ScriptCharacterJpaRepository$Voice(
                   c.id, c.voicePreset, c.gender, c.memberIds)
            from ScriptCharacterEntity c where c.scriptId = :scriptId order by c.sortOrder
            """)
    List<Voice> voices(UUID scriptId);

    /** 배역과, 함께 말하는 줄의 묶음 배역이면 그 멤버. */
    interface Members {
        UUID id();
        UUID[] memberIds();
    }

    record Group(UUID id, UUID[] memberIds) implements Members {
    }

    /** 배역의 이름과 특성, 묶음 배역이면 그 멤버. */
    record Cast(UUID id, String name, CharacterGender gender, CharacterAgeBand ageBand, UUID[] memberIds) implements Members {
    }

    @Query("""
            select new com.acttub.actingapi.reading.reading.ScriptCharacterJpaRepository$Cast(
                   c.id, c.name, c.gender, c.ageBand, c.memberIds)
            from ScriptCharacterEntity c where c.scriptId = :scriptId order by c.sortOrder
            """)
    List<Cast> cast(UUID scriptId);

    @Query("""
            select new com.acttub.actingapi.reading.reading.ScriptCharacterJpaRepository$Group(c.id, c.memberIds)
            from ScriptCharacterEntity c where c.scriptId = :scriptId
            """)
    List<Group> members(UUID scriptId);

    /** 이름을 맞바꾸는 동안만 같은 이름을 허용한다. 커밋 때 유일성을 검사한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "SET CONSTRAINTS uq_script_characters_script_name DEFERRED", nativeQuery = true)
    void deferNames();
}
