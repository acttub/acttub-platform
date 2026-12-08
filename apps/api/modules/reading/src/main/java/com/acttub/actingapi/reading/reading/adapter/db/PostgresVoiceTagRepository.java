package com.acttub.actingapi.reading.reading.adapter.db;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.app.VoiceTagRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 상대역 말투의 Postgres 구현(SOMA-1231). 문장은 Spring Data 저장소에 있다. */
@Repository
class PostgresVoiceTagRepository implements VoiceTagRepository {
    private final ReadingVoiceTagJpaRepository rows;
    private final TransactionTemplate transaction;

    PostgresVoiceTagRepository(ReadingVoiceTagJpaRepository rows, PlatformTransactionManager manager) {
        this.rows = rows;
        this.transaction = new TransactionTemplate(manager);
    }

    @Override
    public Map<UUID, LineTone> lineTones(UUID userId, Collection<UUID> lineIds) {
        Map<UUID, LineTone> tones = new LinkedHashMap<>();
        if (lineIds.isEmpty()) return tones;
        for (ReadingVoiceTagJpaRepository.Toned row : rows.toned(userId, Set.copyOf(lineIds))) {
            StoredTag stored = row.getTag() == null ? null : new StoredTag(row.getTagHash(), row.getTag());
            tones.put(row.getLineId(), new LineTone(row.getScriptId(), row.getTone(), row.getText(), row.getSpeech(), stored));
        }
        return tones;
    }

    @Override
    public Map<UUID, StoredTag> tags(Collection<UUID> lineIds) {
        Map<UUID, StoredTag> tags = new LinkedHashMap<>();
        if (lineIds.isEmpty()) return tags;
        for (ReadingVoiceTagJpaRepository.Stored row : rows.stored(Set.copyOf(lineIds))) {
            tags.put(row.getLineId(), new StoredTag(row.getTextHash(), row.getTag()));
        }
        return tags;
    }

    /** 줄마다 따로 넣는다. 모델을 기다리는 사이 지워진 줄은 외래 키에 걸리므로 그 줄만 건너뛴다. */
    @Override
    public void save(Map<UUID, StoredTag> tags, String model, Instant now) {
        tags.forEach((lineId, tag) -> {
            try {
                transaction.executeWithoutResult(status -> rows.upsert(lineId, tag.textHash(), tag.tag(), model, now));
            } catch (DataIntegrityViolationException deletedLine) {
                // 줄이 지워졌다 — 태그도 필요 없다.
            }
        });
    }
}
