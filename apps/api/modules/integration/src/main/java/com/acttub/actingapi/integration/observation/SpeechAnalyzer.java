package com.acttub.actingapi.integration.observation;

import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

/**
 * 소리를 받아 적는다. {@code longest} 뒤의 소리는 버린다. {@code practiceSessionId} 는 AI 호출 기록을 그 회차에 잇는 데 쓴다.
 */
@FunctionalInterface
public interface SpeechAnalyzer {
    SpeechAnalysis analyze(Path media, Duration longest, UUID practiceSessionId, UUID userId);
}
