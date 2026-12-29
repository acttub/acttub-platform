package com.acttub.actingapi.integration.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import com.acttub.actingapi.integration.process.ChildProcess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AudioExtractorTest {
    private static final Duration LONGEST = Duration.ofSeconds(185);

    @TempDir Path temporary;

    @Test
    void extractsMonoPcmWithOneThreadAndPreservesOriginal() throws Exception {
        Path video = Files.writeString(temporary.resolve("take.mp4"), "video");
        var extractor = new AudioExtractor((command, timeout) -> {
            assertThat(command).containsExactly("ffmpeg", "-y", "-abort_on", "empty_output",
                    "-threads", "1", "-max_pixels", "9437184", "-f", "mov", "-protocol_whitelist", "file", "-i", video.toString(),
                    "-vn", "-af", "aselect='gte(sample_rate,4000)',aresample=16000,atrim=end_sample=2960000", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", "-threads", "1",
                    command.getLast());
            assertThat(timeout).isEqualTo(Duration.ofSeconds(120));
            Files.writeString(Path.of(command.getLast()), "wav");
        });

        Path audio = extractor.extract(video, LONGEST);

        assertThat(audio).exists().hasExtension("wav");
        assertThat(video).hasContent("video");
        Files.delete(audio);
    }

    @Test
    void failedOrEmptyExtractionRemovesPartialAudioAndRetainsCause() throws Exception {
        Path video = Files.writeString(temporary.resolve("take.mp4"), "video");
        var failure = new IOException("ffmpeg failed");
        var output = new AtomicReference<Path>();
        var extractor = new AudioExtractor((command, timeout) -> {
            output.set(Path.of(command.getLast()));
            Files.writeString(output.get(), "partial");
            throw failure;
        });
        assertThatThrownBy(() -> extractor.extract(video, LONGEST)).isInstanceOf(IllegalStateException.class).hasCause(failure);
        assertThat(output.get()).doesNotExist();
        assertThat(video).exists();

        var empty = new AudioExtractor((command, timeout) -> output.set(Path.of(command.getLast())));
        assertThatThrownBy(() -> empty.extract(video, LONGEST)).isInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("ffmpeg produced empty audio");
        assertThat(output.get()).doesNotExist();
    }

    /** 상한을 넘는 소리는 자르고, 파일에 적힌 시각이 실제 소리와 달라도 상한을 지킨다. 짧은 소리는 끝까지 뽑는다. */
    @Test
    void theExtractedSoundNeverExceedsTheLimit() throws Exception {
        assumeTrue(ChildProcess.find("ffmpeg") != null, "ffmpeg 가 없다");
        Path take = temporary.resolve("take.m4a");
        assumeTrue(new ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "sine=r=44100:d=20", "-c:a", "aac",
                take.toString()).start().waitFor() == 0, "ffmpeg 가 시험 소리를 만들지 못했다");
        byte[] bytes = Files.readAllBytes(take);
        // 소리 조각 하나의 길이를 실제(1,024)보다 짧게 적고, 앞뒤를 자르는 편집 목록은 읽지 않게 한다.
        ByteBuffer file = ByteBuffer.wrap(bytes);
        int times = indexOf(bytes, "stts");
        for (int entry = 0; entry < file.getInt(times + 8); entry++) file.putInt(times + 16 + entry * 8, 100);
        file.put(indexOf(bytes, "edts"), "free".getBytes(StandardCharsets.US_ASCII));
        Path mislabeled = Files.write(temporary.resolve("mislabeled.m4a"), bytes);

        assertThat(seconds(new AudioExtractor().extract(take, Duration.ofSeconds(60)))).isBetween(19.9, 20.2);
        assertThat(seconds(new AudioExtractor().extract(take, Duration.ofSeconds(5)))).isBetween(4.99, 5.01);
        assertThat(seconds(new AudioExtractor().extract(mislabeled, Duration.ofSeconds(5)))).isBetween(4.99, 5.01);
    }

    /** 기기가 쓰지 않는 표본율의 소리는 버린다. 남은 소리가 없으면 빈 WAV 를 내지 않고 실패한다. */
    @Test
    void aSoundWithAnAbsurdSampleRateIsAFailureInsteadOfAnEmptyFile() throws Exception {
        assumeTrue(ChildProcess.find("ffmpeg") != null, "ffmpeg 가 없다");
        Path slow = temporary.resolve("slow.mov");
        assumeTrue(new ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "anullsrc=r=100:cl=mono", "-t", "1",
                "-c:a", "pcm_s16le", slow.toString()).start().waitFor() == 0, "ffmpeg 가 시험 소리를 만들지 못했다");

        assertThatThrownBy(() -> new AudioExtractor().extract(slow, LONGEST)).isInstanceOf(IllegalStateException.class)
                .hasRootCauseInstanceOf(Ffmpeg.ExitFailure.class);
    }

    private static int indexOf(byte[] bytes, String box) {
        int at = new String(bytes, StandardCharsets.ISO_8859_1).indexOf(box);
        assertThat(at).isPositive();
        return at;
    }

    /** 16kHz 모노 16비트라 1초가 32,000바이트다. */
    private static double seconds(Path wav) throws IOException {
        return Files.size(wav) / 32_000.0;
    }
}
