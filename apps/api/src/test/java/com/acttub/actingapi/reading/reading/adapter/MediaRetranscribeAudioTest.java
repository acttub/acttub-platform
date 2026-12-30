package com.acttub.actingapi.reading.reading.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import com.acttub.actingapi.reading.reading.app.RetranscribeAudio;
import com.acttub.actingapi.integration.media.AudioExtractor;
import com.acttub.actingapi.integration.observation.NoSpeechInResponse;
import com.acttub.actingapi.integration.observation.SpeechAnalysis;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 받아쓰기 결과를 글로 넘기고, 결과가 없으면 빈 글이다. 리딩 녹음은 코칭 회차 id 없이 부른다. */
class MediaRetranscribeAudioTest {

    @Test
    void passesTheTranscriptWithoutASessionId() {
        Object[] seen = new Object[2];
        MediaRetranscribeAudio audio = new MediaRetranscribeAudio(new AudioExtractor(), (path, session, user) -> {
            seen[0] = session;
            seen[1] = user;
            return new SpeechAnalysis("대사 하나", 3.0, List.of(), List.of());
        });
        assertThat(audio.transcribe(Path.of("line.m4a"))).isEqualTo("대사 하나");
        assertThat(seen).containsOnlyNulls();
    }

    @Test
    void missingResultIsBlank() {
        assertThat(new MediaRetranscribeAudio(new AudioExtractor(), (path, session, user) -> null).transcribe(Path.of("a.m4a")))
                .isEmpty();
        assertThat(new MediaRetranscribeAudio(new AudioExtractor(),
                (path, session, user) -> new SpeechAnalysis(null, 0, List.of(), List.of())).transcribe(Path.of("a.m4a")))
                .isEmpty();
    }

    @Test
    void modelAnswerWithoutSpeechIsBlankButOtherFailuresStillThrow() {
        MediaRetranscribeAudio silent = new MediaRetranscribeAudio(new AudioExtractor(), (path, session, user) -> {
            throw new RuntimeException("audio transcription failed", new NoSpeechInResponse("no word annotations"));
        });
        assertThat(silent.transcribe(Path.of("a.m4a"))).isEmpty();
        MediaRetranscribeAudio down = new MediaRetranscribeAudio(new AudioExtractor(), (path, session, user) -> {
            throw new RuntimeException("audio transcription failed", new IllegalStateException("model down"));
        });
        assertThatThrownBy(() -> down.transcribe(Path.of("a.m4a"))).hasRootCauseMessage("model down");
    }

    /** 실제 ffmpeg — 소리 있는 m4a 와 무음 m4a 를 만들어 한 번에 뽑고 잰다. ffmpeg 가 없으면 건너뛴다. */
    @Test
    void extractsAtMostTheRequestedLengthAndMeasuresIt(@TempDir Path directory) throws Exception {
        Path tone = make(directory.resolve("tone.m4a"), "sine=frequency=440:duration=3");
        Path silence = make(directory.resolve("silence.m4a"), "anullsrc=r=44100:cl=stereo:d=1");
        MediaRetranscribeAudio audio = new MediaRetranscribeAudio(new AudioExtractor(), (path, session, user) -> null);

        RetranscribeAudio.Sound cut = audio.extract(tone, Duration.ofSeconds(2));
        assertThat(cut.length()).isCloseTo(Duration.ofSeconds(2), Duration.ofMillis(100));
        assertThat(cut.peakDb()).isBetween(-40.0, 0.0);
        assertThat(cut.wav()).exists();
        assertThat(audio.extract(tone, Duration.ofSeconds(10)).length()).isCloseTo(Duration.ofSeconds(3), Duration.ofMillis(200));
        assertThat(audio.extract(silence, Duration.ofSeconds(10)).peakDb()).isEqualTo(Double.NEGATIVE_INFINITY);

        Path broken = Files.writeString(directory.resolve("broken.m4a"), "not audio");
        assertThatThrownBy(() -> audio.extract(broken, Duration.ofSeconds(10))).isInstanceOf(IllegalStateException.class);
    }

    private static Path make(Path out, String source) throws Exception {
        try {
            int status = new ProcessBuilder("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", source, "-c:a", "aac", out.toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start().waitFor();
            assumeTrue(status == 0, "ffmpeg 가 aac 파일을 만들지 못해 건너뛴다");
        } catch (IOException missing) {
            assumeTrue(false, "ffmpeg 가 없어 실제 측정은 건너뛴다");
        }
        return out;
    }
}
