package com.acttub.actingapi.reading.reading.adapter.db;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.schema.ReadingVoiceTagEntity;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code reading_voice_tags} 를 읽고 쓰는 문장과 말투를 읽는 문장(apps/api/CONTRACT.md §5-9). */
interface ReadingVoiceTagJpaRepository extends Repository<ReadingVoiceTagEntity, UUID> {

    /** 내 대본의 줄과 그 대본의 말투, 저장한 태그. */
    interface Toned {
        UUID getLineId();

        UUID getScriptId();

        String getTone();

        String getText();

        String getSpeech();

        String getTagHash();

        String getTag();
    }

    @Query("""
            select l.id as lineId, l.scriptId as scriptId, s.voiceTone as tone, l.text as text, l.speech as speech,
                   t.textHash as tagHash, t.tag as tag
            from ScriptLineEntity l
            join ScriptEntity s on s.id = l.scriptId
            left join ReadingVoiceTagEntity t on t.lineId = l.id
            where l.id in :lineIds and s.userId = :userId
            """)
    List<Toned> toned(UUID userId, Collection<UUID> lineIds);

    interface Stored {
        UUID getLineId();

        String getTextHash();

        String getTag();
    }

    @Query("select t.lineId as lineId, t.textHash as textHash, t.tag as tag from ReadingVoiceTagEntity t where t.lineId in :lineIds")
    List<Stored> stored(Collection<UUID> lineIds);

    /** 줄마다 한 행이다. 있으면 새 태그로 덮는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ReadingVoiceTagEntity (lineId, textHash, tag, model, createdAt)
            values (:lineId, :textHash, :tag, :model, :now)
            on conflict (lineId) do update
            set textHash = excluded.textHash, tag = excluded.tag, model = excluded.model, createdAt = excluded.createdAt
            """)
    int upsert(UUID lineId, String textHash, String tag, String model, Instant now);
}
