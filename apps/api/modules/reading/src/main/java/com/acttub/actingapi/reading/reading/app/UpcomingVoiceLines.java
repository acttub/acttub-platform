package com.acttub.actingapi.reading.reading.app;

import java.util.UUID;

/** 고품질 목소리가 회차에서 읽는 것. 대본은 {@link #load} 로 한 번만 읽고, 붙드는 동안에는 {@link #currentLine} 만 다시 읽는다. */
public interface UpcomingVoiceLines {
    /** 내 회차의 대사 줄. 없거나 남의 회차면 {@code null}. */
    SessionLines load(UUID userId, UUID sessionId);

    /** 내 회차에서 지금 읽는 줄. 끝났거나 없거나 남의 회차면 {@code null}. */
    UUID currentLine(UUID userId, UUID sessionId);
}
