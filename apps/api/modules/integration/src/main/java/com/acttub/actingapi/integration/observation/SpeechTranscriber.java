package com.acttub.actingapi.integration.observation;

import java.nio.file.Path;
import java.util.UUID;

/** 이미 뽑아 둔 소리(16kHz 모노 WAV)를 받아쓴다. 영상이나 다른 형식은 {@link SpeechAnalyzer} 가 소리를 뽑아 여기로 넘긴다. */
public interface SpeechTranscriber {
    SpeechAnalysis transcribe(Path wav, UUID practiceSessionId, UUID userId);
}
