package com.acttub.actingapi.reading.reading;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 한 회차의 대본 구간과 내 배역, 줄마다 마지막 녹음을 같은 읽기 트랜잭션에서 모은다. */
@Service
class ReadingVoiceMaterials {
    record Material(Set<UUID> myCharacterIds, List<ReadingVoiceMaterial.Line> lines,
            List<ReadingVoiceMaterial.Recording> recordings) {
    }

    private final ReadingSessionJpaRepository sessions;
    private final ScriptLineJpaRepository scriptLines;
    private final ReadingRecordingJpaRepository recordings;

    ReadingVoiceMaterials(ReadingSessionJpaRepository sessions,
            ScriptLineJpaRepository scriptLines, ReadingRecordingJpaRepository recordings) {
        this.sessions = sessions;
        this.scriptLines = scriptLines;
        this.recordings = recordings;
    }

    @Transactional(readOnly = true)
    public Material material(UUID userId, UUID readingSessionId) {
        ReadingSessionJpaRepository.Range session = sessions.range(readingSessionId, userId).orElse(null);
        if (session == null) {
            return null;
        }
        Set<UUID> mine = Set.copyOf(List.of(session.myCharacterIds()));
        List<ReadingVoiceMaterial.Line> lines =
                scriptLines.castInRange(session.scriptId(), session.startLineId(), session.endLineId()).stream()
                        .map(row -> new ReadingVoiceMaterial.Line(row.id(), row.ordinal(), row.kind().dbValue(),
                                row.text(), row.characterId(), row.characterName()))
                        .toList();
        return new Material(mine, lines, recordings.latestOfSession(readingSessionId, userId));
    }
}
