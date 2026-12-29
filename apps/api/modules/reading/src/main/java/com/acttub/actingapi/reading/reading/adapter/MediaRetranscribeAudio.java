package com.acttub.actingapi.reading.reading.adapter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import com.acttub.actingapi.reading.reading.app.RetranscribeAudio;
import com.acttub.actingapi.reading.reading.app.WavPcm;
import com.acttub.actingapi.integration.media.AudioExtractor;
import com.acttub.actingapi.integration.observation.NoSpeechInResponse;
import com.acttub.actingapi.integration.observation.SpeechAnalysis;
import com.acttub.actingapi.integration.observation.SpeechTranscriber;

/**
 * 소리 뽑기는 ffmpeg, 받아쓰기는 코칭이 쓰는 받아쓰기 모델(ko-KR, 들은 그대로)이다. 모델에 보낼 16kHz 모노 WAV 를 한 번 뽑아 크기와 길이도
 * 그것으로 잰다. 리딩 녹음은 코칭 회차가 아니라 LLM 기록(회차 id)에 남기지 않는다.
 */
class MediaRetranscribeAudio implements RetranscribeAudio {
    private final AudioExtractor extractor;
    private final SpeechTranscriber speech;

    MediaRetranscribeAudio(AudioExtractor extractor, SpeechTranscriber speech) {
        this.extractor = extractor;
        this.speech = speech;
    }

    @Override
    public Sound extract(Path recording, Duration longest) {
        Path wav = extractor.extract(recording, longest);
        try {
            WavPcm.Level level = WavPcm.level(Files.readAllBytes(wav));
            return new Sound(wav, level.length(), level.peakDb());
        } catch (IOException | RuntimeException failure) {
            try {
                Files.deleteIfExists(wav);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw new IllegalStateException("audio level measurement failed", failure);
        }
    }

    @Override
    public String transcribe(Path wav) {
        SpeechAnalysis analysis;
        try {
            analysis = speech.transcribe(wav, null, null);
        } catch (RuntimeException failure) {
            // 모델이 답은 했는데 받아쓴 말이 없으면 실패가 아니라 말이 없는 녹음이다. 다시 보내도 같은 답이라 빈 글로 끝낸다.
            if (NoSpeechInResponse.within(failure)) {
                return "";
            }
            throw failure;
        }
        return analysis == null || analysis.transcript() == null ? "" : analysis.transcript();
    }
}
