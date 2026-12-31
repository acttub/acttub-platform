package com.acttub.actingapi.reading.reading;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.SessionLines.Dialogue;
import com.acttub.actingapi.reading.reading.SessionLines.Role;
import org.springframework.stereotype.Service;

/** 목소리 요청이 보는 회차. 상대 대사를 요청할 때마다 도는 길이라 회차 상세와 대본 상세를 쓰지 않고 필요한 칸만 세 문장으로 읽는다. */
@Service
class UpcomingVoiceLines {
    private final ReadingSessionJpaRepository sessions;
    private final ScriptCharacterJpaRepository characters;
    private final ScriptLineJpaRepository lines;

    UpcomingVoiceLines(ReadingSessionJpaRepository sessions, ScriptCharacterJpaRepository characters, ScriptLineJpaRepository lines) {
        this.sessions = sessions;
        this.characters = characters;
        this.lines = lines;
    }

    SessionLines load(UUID userId, UUID sessionId) {
        ReadingSessionJpaRepository.Range session = sessions.range(sessionId, userId).orElse(null);
        if (session == null) {
            return null;
        }
        List<Role> roles = characters.voices(session.scriptId()).stream()
                .map(row -> new Role(row.id(), row.voicePreset(), row.gender(),
                        row.memberIds() == null ? List.of() : List.of(row.memberIds())))
                .toList();
        List<Dialogue> dialogues = lines.dialogues(session.scriptId(), session.startLineId(), session.endLineId()).stream()
                .map(row -> new Dialogue(row.id(), row.characterId(), row.text(), row.speech()))
                .toList();
        return SessionLines.of(roles, dialogues, List.of(session.myCharacterIds()), session.currentLineId());
    }

    UUID currentLine(UUID userId, UUID sessionId) {
        return sessions.currentLine(sessionId, userId).orElse(null);
    }
}
