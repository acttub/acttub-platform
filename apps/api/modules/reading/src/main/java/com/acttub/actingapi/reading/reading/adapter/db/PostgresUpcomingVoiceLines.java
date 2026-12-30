package com.acttub.actingapi.reading.reading.adapter.db;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.app.SessionLines;
import com.acttub.actingapi.reading.reading.app.SessionLines.Dialogue;
import com.acttub.actingapi.reading.reading.app.SessionLines.Role;
import com.acttub.actingapi.reading.reading.app.UpcomingVoiceLines;
import org.springframework.stereotype.Repository;

/** 목소리 요청이 보는 회차. 상대 대사를 요청할 때마다 도는 길이라 회차 상세와 대본 상세를 쓰지 않고 필요한 칸만 세 문장으로 읽는다. */
@Repository
class PostgresUpcomingVoiceLines implements UpcomingVoiceLines {
    private final ReadingSessionJpaRepository sessions;
    private final ScriptCharacterJpaRepository characters;
    private final ScriptLineJpaRepository lines;

    PostgresUpcomingVoiceLines(ReadingSessionJpaRepository sessions, ScriptCharacterJpaRepository characters, ScriptLineJpaRepository lines) {
        this.sessions = sessions;
        this.characters = characters;
        this.lines = lines;
    }

    @Override
    public SessionLines load(UUID userId, UUID sessionId) {
        ReadingSessionJpaRepository.Range session = sessions.range(sessionId, userId).orElse(null);
        if (session == null) {
            return null;
        }
        List<Role> roles = characters.voices(session.getScriptId()).stream()
                .map(row -> new Role(row.getId(), row.getVoicePreset(), row.getGender(),
                        row.getMemberIds() == null ? List.of() : List.of(row.getMemberIds())))
                .toList();
        List<Dialogue> dialogues = lines.dialogues(session.getScriptId(), session.getStartLineId(), session.getEndLineId()).stream()
                .map(row -> new Dialogue(row.getId(), row.getCharacterId(), row.getText(), row.getSpeech()))
                .toList();
        return SessionLines.of(roles, dialogues, List.of(session.getMyCharacterIds()), session.getCurrentLineId());
    }

    @Override
    public UUID currentLine(UUID userId, UUID sessionId) {
        return sessions.currentLine(sessionId, userId).orElse(null);
    }
}
