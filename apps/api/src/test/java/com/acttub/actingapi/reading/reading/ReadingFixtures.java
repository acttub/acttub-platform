package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.MemorizationStatus;
import com.acttub.actingapi.platform.schema.ReadingAdvance;
import com.acttub.actingapi.platform.schema.ReadingMode;
import com.acttub.actingapi.platform.schema.ReadingSessionStatus;
import com.acttub.actingapi.platform.schema.ScriptLineKind;
import com.acttub.actingapi.platform.schema.ScriptSource;
import com.acttub.actingapi.platform.schema.TranscriptSource;
import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;
import tools.jackson.databind.JsonNode;

/** 공통 저장 시험에서 리딩 엔티티를 공개하지 않고 실제 Spring Data의 save를 거친다. */
public final class ReadingFixtures {
    private ReadingFixtures() { }

    public static void saveReading(EntityManager manager, UUID userId, JsonNode lineResults) {
        UUID scriptId = UUID.randomUUID(), characterId = UUID.randomUUID(), lineId = UUID.randomUUID();
        UUID readingId = UUID.randomUUID();
        save(manager, ScriptEntity.class, new ScriptEntity(scriptId, userId, "대본", "원문", "d".repeat(64),
                ScriptSource.PASTE, UUID.randomUUID(), "c".repeat(64)));
        manager.flush();
        save(manager, ScriptCharacterEntity.class, new ScriptCharacterEntity(characterId, scriptId, "니나", 0, null));
        manager.flush();
        save(manager, ScriptLineEntity.class,
                new ScriptLineEntity(lineId, scriptId, 1, ScriptLineKind.DIALOGUE, characterId, "안녕"));
        manager.flush();
        save(manager, ReadingSessionEntity.class, new ReadingSessionEntity(readingId, scriptId, userId,
                UUID.randomUUID(), new UUID[]{characterId}, ReadingMode.READ, lineId, lineId, ReadingAdvance.SILENCE,
                true, ReadingSessionStatus.IN_PROGRESS, lineId, lineResults));
        manager.flush();
        save(manager, ReadingRecordingEntity.class, new ReadingRecordingEntity(UUID.randomUUID(), userId, readingId,
                lineId, UUID.randomUUID(), 1, "reading/" + userId + ".m4a", "audio/mp4", 1, 1, null,
                TranscriptSource.NONE, null));
        save(manager, LineMemorizationEntity.class,
                new LineMemorizationEntity(UUID.randomUUID(), userId, lineId, MemorizationStatus.MEMORIZED));
        save(manager, ScriptUploadEntity.class, new ScriptUploadEntity(UUID.randomUUID(), userId,
                "scripts/" + userId + ".pdf", "대본.pdf", 1, Instant.now()));
        manager.flush();
        save(manager, ScriptImportEntity.class, new ScriptImportEntity(UUID.randomUUID(), userId, UUID.randomUUID(),
                "e".repeat(64), "대본", "file", "원문", "f".repeat(64)));
        save(manager, ScriptCocreationEntity.class,
                new ScriptCocreationEntity(UUID.randomUUID(), userId, UUID.randomUUID()));
        save(manager, ReadingPronunciationReportEntity.class,
                new ReadingPronunciationReportEntity(UUID.randomUUID(), readingId, userId, "queued"));
        save(manager, ReadingSessionRatingEntity.class, new ReadingSessionRatingEntity(UUID.randomUUID(), readingId,
                userId, "good", null, UUID.randomUUID(), Instant.now(), Instant.now()));
        manager.flush();
    }

    private static <T> void save(EntityManager manager, Class<T> type, T entity) {
        new SimpleJpaRepository<T, UUID>(type, manager).save(entity);
    }
}
