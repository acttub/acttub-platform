package com.acttub.actingapi.reading.reading.adapter.db;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.schema.ScriptLineEntity;
import com.acttub.actingapi.platform.schema.ScriptLineKind;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.Repository;

/** {@code script_lines} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). */
interface ScriptLineJpaRepository extends Repository<ScriptLineEntity, UUID> {

    /** 줄과 그 배역의 이름. 지문·장면은 배역이 없다. */
    interface Cast {
        UUID getId();

        int getOrdinal();

        ScriptLineKind getKind();

        String getText();

        UUID getCharacterId();

        String getCharacterName();
    }

    /** 줄의 순서·종류·배역. */
    interface Outline {
        UUID getId();

        int getOrdinal();

        ScriptLineKind getKind();

        UUID getCharacterId();
    }

    @Query("""
            select l.id as id, l.ordinal as ordinal, l.kind as kind, l.characterId as characterId
            from ScriptLineEntity l where l.scriptId = :scriptId order by l.ordinal
            """)
    List<Outline> outline(UUID scriptId);

    /** 잠근 줄의 순번·종류·배역. */
    interface Locked {
        int getOrdinal();

        ScriptLineKind getKind();

        UUID getCharacterId();
    }

    /** 방언 덕에 {@code for update} 로 나간다(§5-2). 이 잠금이 그 줄을 가리키는 새 녹음·암기 표시·회차를 막는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select l.ordinal as ordinal, l.kind as kind, l.characterId as characterId
            from ScriptLineEntity l where l.id = :lineId and l.scriptId = :scriptId
            """)
    Optional<Locked> lock(UUID lineId, UUID scriptId);

    @Query("select count(*) from ScriptLineEntity l where l.scriptId = :scriptId and l.id <> :lineId")
    long countOthers(UUID scriptId, UUID lineId);

    /** 대본의 줄 수와 본문 총량, 그 가운데 {@code lineId} 줄의 본문 길이. 길이는 코드 포인트로 센다. */
    interface Size {
        long getLines();

        long getChars();

        long getOwn();
    }

    @Query("""
            select count(*) as lines, sum(length(l.text)) as chars, sum(case when l.id = :lineId then length(l.text) else 0 end) as own
            from ScriptLineEntity l where l.scriptId = :scriptId
            """)
    Size size(UUID scriptId, UUID lineId);

    /** 줄의 id 와 순번. */
    interface Numbered {
        UUID getId();

        int getOrdinal();
    }

    /** 그 순번의 바로 뒤 대사와 바로 앞 대사, 뒤의 것부터. 없는 쪽은 빠진다. */
    @Query("""
            select l.id as id, l.ordinal as ordinal from ScriptLineEntity l
            where l.scriptId = :scriptId
              and l.ordinal in (
                  (select min(a.ordinal) from ScriptLineEntity a where a.scriptId = :scriptId and a.ordinal > :ordinal
                      and a.kind = com.acttub.actingapi.platform.schema.ScriptLineKind.DIALOGUE),
                  (select max(b.ordinal) from ScriptLineEntity b where b.scriptId = :scriptId and b.ordinal < :ordinal
                      and b.kind = com.acttub.actingapi.platform.schema.ScriptLineKind.DIALOGUE))
            order by l.ordinal desc
            """)
    List<Numbered> dialoguesBeside(UUID scriptId, int ordinal);

    /** 글이 {@code null} 이거나 지금 글과 같으면 말과 읽을 글을 그대로 두고, 바뀌면 비운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptLineEntity l
            set l.kind = :kind, l.characterId = :characterId, l.text = coalesce(:text, l.text),
                l.lang = case when :text is null or :text = l.text then l.lang end,
                l.speech = case when :text is null or :text = l.text then l.speech end
            where l.id = :lineId
            """)
    int edit(UUID lineId, ScriptLineKind kind, UUID characterId, String text);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptLineEntity l
            set l.text = :text,
                l.lang = case when :text = l.text then l.lang end,
                l.speech = case when :text = l.text then l.speech end
            where l.id = :lineId
            """)
    int retext(UUID lineId, String text);

    /** {@code ordinal} 뒤의 줄을 한 칸씩 민다. 순번 유일 제약은 문장이 끝날 때 검사한다(V154). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ScriptLineEntity l set l.ordinal = l.ordinal + 1 where l.scriptId = :scriptId and l.ordinal > :ordinal")
    int shift(UUID scriptId, int ordinal);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ScriptLineEntity (id, scriptId, ordinal, kind, characterId, text)
            values (:id, :scriptId, :ordinal, :kind, :characterId, :text)
            """)
    int insert(UUID id, UUID scriptId, int ordinal, ScriptLineKind kind, UUID characterId, String text);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ScriptLineEntity l where l.id = :lineId")
    int delete(UUID lineId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ScriptLineEntity l where l.scriptId = :scriptId")
    int deleteOfScript(UUID scriptId);

    /** 줄의 모든 내용. */
    record Content(UUID id, int ordinal, ScriptLineKind kind, UUID characterId, String text, String lang, String speech) {
    }

    @Query("""
            select new com.acttub.actingapi.reading.reading.adapter.db.ScriptLineJpaRepository$Content(
                       l.id, l.ordinal, l.kind, l.characterId, l.text, l.lang, l.speech)
            from ScriptLineEntity l where l.scriptId = :scriptId order by l.ordinal
            """)
    List<Content> content(UUID scriptId);

    /** 줄의 종류와 배역, 장면 머리의 글, 구간 안 대사 줄의 소리 낼 글. */
    record Reading(UUID id, ScriptLineKind kind, UUID characterId, String heading, String spoken) {
    }

    /**
     * 대본 줄을 한 번 읽어 표시값(장면 이름)과 구간 대사를 함께 낸다. 글은 장면 머리와 구간 안 대사만 읽는다. 구간이
     * 없으면({@code null}) 구간 대사도 없다. Hibernate 는 {@code regexp_replace} 의 형을 몰라 글로 바꿔야 {@link Reading}
     * 생성자를 찾는다({@code cast(… as varchar)} 로 나간다).
     */
    @Query("""
            select new com.acttub.actingapi.reading.reading.adapter.db.ScriptLineJpaRepository$Reading(l.id, l.kind, l.characterId,
                   case when l.kind = com.acttub.actingapi.platform.schema.ScriptLineKind.SCENE then l.text end,
                   case when l.kind = com.acttub.actingapi.platform.schema.ScriptLineKind.DIALOGUE
                         and l.ordinal between (select s.ordinal from ScriptLineEntity s where s.id = :startLineId)
                                           and (select e.ordinal from ScriptLineEntity e where e.id = :endLineId)
                        then coalesce(cast(regexp_replace(l.speech, '⟦[a-z][a-z]⟧', ' ', 'g') as String), l.text) end)
            from ScriptLineEntity l
            where l.scriptId = :scriptId
            order by l.ordinal
            """)
    List<Reading> reading(UUID scriptId, UUID startLineId, UUID endLineId);

    /** 대사 줄 하나의 소리 낼 글({@link Reading#spoken} 과 같은 글). */
    record Spoken(UUID id, String text) {
    }

    /** 진행 저장이 반영될 회차(진행 중이고 순번이 저장된 것보다 큼)면 그 대본의 대사 전부. 아니면 빈 목록이다. */
    @Query("""
            select new com.acttub.actingapi.reading.reading.adapter.db.ScriptLineJpaRepository$Spoken(l.id,
                   coalesce(cast(regexp_replace(l.speech, '⟦[a-z][a-z]⟧', ' ', 'g') as String), l.text))
            from ReadingSessionEntity rs join ScriptLineEntity l on l.scriptId = rs.scriptId
            where rs.id = :sessionId and rs.userId = :userId and rs.progressSeq < :progressSeq
              and rs.status = com.acttub.actingapi.platform.schema.ReadingSessionStatus.IN_PROGRESS
              and l.kind = com.acttub.actingapi.platform.schema.ScriptLineKind.DIALOGUE
            """)
    List<Spoken> spokenOf(UUID sessionId, UUID userId, long progressSeq);

    /** 대사 줄의 배역과 글, 상대역 목소리가 읽을 글(줄 글과 같으면 {@code null}). */
    interface Dialogue {
        UUID getId();

        UUID getCharacterId();

        String getText();

        String getSpeech();
    }

    /** 시작 줄과 끝 줄 사이의 대사 줄, 순번대로. */
    @Query("""
            select l.id as id, l.characterId as characterId, l.text as text, l.speech as speech
            from ScriptLineEntity l
            where l.scriptId = :scriptId and l.kind = com.acttub.actingapi.platform.schema.ScriptLineKind.DIALOGUE
              and l.ordinal between (select s.ordinal from ScriptLineEntity s where s.id = :startLineId)
                                and (select e.ordinal from ScriptLineEntity e where e.id = :endLineId)
            order by l.ordinal
            """)
    List<Dialogue> dialogues(UUID scriptId, UUID startLineId, UUID endLineId);

    /** 구간은 시작 줄과 끝 줄의 순번 사이다. 대본을 고쳐 끝 줄이 사라졌으면 대본 끝까지로 본다. */
    @Query("""
            select l.id as id, l.ordinal as ordinal, l.kind as kind, l.text as text, l.characterId as characterId,
                   c.name as characterName
            from ScriptLineEntity l left join ScriptCharacterEntity c on c.id = l.characterId
            where l.scriptId = :scriptId
              and l.ordinal >= coalesce((select s.ordinal from ScriptLineEntity s where s.id = :startLineId), 0)
              and l.ordinal <= coalesce((select e.ordinal from ScriptLineEntity e where e.id = :endLineId), 2147483647)
            order by l.ordinal
            """)
    List<Cast> castInRange(UUID scriptId, UUID startLineId, UUID endLineId);
}
