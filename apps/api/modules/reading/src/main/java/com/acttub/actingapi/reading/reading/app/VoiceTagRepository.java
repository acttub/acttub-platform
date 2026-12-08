package com.acttub.actingapi.reading.reading.app;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** 상대역 말투의 저장소(reading.cloud-voice 「상대역 말투」, SOMA-1231) — 대본의 말투와 줄마다 만든 장면 태그. */
public interface VoiceTagRepository {

    /** 내 대본의 줄마다 그 대본·말투·줄 글과 저장한 태그(줄 id → 값). 없는 줄·남의 줄은 빠진다. */
    Map<UUID, LineTone> lineTones(UUID userId, Collection<UUID> lineIds);

    /**
     * @param tone 대본의 말투
     * @param text 줄 글, {@code speech} 는 상대역이 읽을 글(없으면 {@code null})
     * @param stored 저장한 태그. 없으면 {@code null}
     */
    record LineTone(UUID scriptId, String tone, String text, String speech, StoredTag stored) {
    }

    /** @param textHash 태그를 만든 때의 줄 글 지문 — 지금 글과 다르면 쓰지 않는다 */
    record StoredTag(String textHash, String tag) {
    }

    /** 저장한 태그(줄 id → 태그). 없는 줄은 빠진다. */
    Map<UUID, StoredTag> tags(Collection<UUID> lineIds);

    /** 줄마다 태그를 넣거나 바꾼다. 그사이 지워진 줄은 건너뛴다. */
    void save(Map<UUID, StoredTag> tags, String model, Instant now);
}
