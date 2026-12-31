package com.acttub.actingapi.integration.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import com.acttub.actingapi.integration.process.ChildProcess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 올라온 영상을 재고 거르는 자리. 판정은 흉내 낸 실행기로, 실제 파일은 ffprobe 로 본다(없으면 건너뛰고 CI 는 설치한다). */
class VideoProbeTest {
    @TempDir
    Path directory;

    @Test
    void roundsHalfEvenAndOpensTheInputAsAVideoOnly() throws Exception {
        List<List<String>> commands = new ArrayList<>();
        VideoProbe probe = new VideoProbe((command, timeout) -> {
            commands.add(command);
            assertThat(timeout).isEqualTo(Duration.ofSeconds(30));
            return measured(720, 1280, "1.2345");
        });

        assertThat(probe.durationMs("take.mp4")).isEqualTo(1234);
        assertThat(commands).containsExactly(List.of("ffprobe", "-v", "error", "-threads", "1", "-max_pixels", "9437184",
                "-f", "mov", "-protocol_whitelist", "file", "-i", "take.mp4",
                "-show_entries", "stream=codec_type,width,height,sample_rate:format=duration", "-of", "default=noprint_wrappers=1"));
    }

    @Test
    void acceptsWhatPhonesRecordAndRejectsLargerFrames() throws Exception {
        for (int[] size : new int[][] {{720, 1280}, {1080, 1920}, {3840, 2160}, {2160, 3840}, {4096, 2160}, {4096, 2304}}) {
            assertThat(probe(measured(size[0], size[1], "10.0")).durationMs("take.mp4")).isEqualTo(10_000);
        }
        for (int[] size : new int[][] {{7680, 4320}, {4320, 7680}, {4096, 4096}, {4098, 100}, {100, 4098}}) {
            assertThatThrownBy(() -> probe(measured(size[0], size[1], "10.0")).durationMs("take.mp4"))
                    .isInstanceOf(VideoProbe.Unusable.class).hasMessageContaining("too large");
        }
    }

    /** 표본율이 터무니없는 소리는 작은 파일도 바꾸는 데 메모리를 수 GB 쓴다. 소리 트랙이 여럿이면 모두 본다. */
    @Test
    void acceptsTheSoundDevicesRecordAndRejectsAbsurdSampleRates() throws Exception {
        for (String rates : List.of("", "sample_rate=0\n", "sample_rate=8000\n", "sample_rate=48000\nsample_rate=192000\n")) {
            assertThat(probe(rates + measured(720, 1280, "10.0")).durationMs("take.mp4")).isEqualTo(10_000);
        }
        for (String rates : List.of("sample_rate=1\n", "sample_rate=100000000\n", "sample_rate=48000\nsample_rate=1\n")) {
            assertThatThrownBy(() -> probe(rates + measured(720, 1280, "10.0")).durationMs("take.mp4"))
                    .isInstanceOf(VideoProbe.Unusable.class).hasMessageContaining("sample rate");
        }
    }

    /** 앨범 그림처럼 뒤에 붙은 영상 트랙의 크기는 보지 않는다. */
    @Test
    void theFrameIsTheFirstVideoTracks() throws Exception {
        String cover = "codec_type=video\nwidth=6000\nheight=6000\n";
        assertThat(probe("codec_type=video\nwidth=720\nheight=1280\n" + cover + "duration=10.0\n").durationMs("take.mp4")).isEqualTo(10_000);
    }

    /** 자막 트랙도 크기를 적거나 N/A 로 적는다. 영상보다 앞에 있어도 화면으로 읽지 않는다. */
    @Test
    void aSubtitleTrackBeforeTheVideoIsNotTheFrame() throws Exception {
        for (String size : List.of("N/A", "320", "6000")) {
            String subtitle = "codec_type=subtitle\nwidth=" + size + "\nheight=" + size + "\n";
            assertThat(probe(subtitle + measured(720, 1280, "10.0")).durationMs("take.mp4")).isEqualTo(10_000);
            assertThatThrownBy(() -> probe(subtitle + measured(7680, 4320, "10.0")).durationMs("take.mp4"))
                    .isInstanceOf(VideoProbe.Unusable.class).hasMessageContaining("too large");
            assertThatThrownBy(() -> probe(subtitle + "duration=10.0\n").durationMs("take.mp4")).isInstanceOf(VideoProbe.Unusable.class);
        }
        Path captions = Files.writeString(directory.resolve("captions.srt"), "1\n00:00:00,000 --> 00:00:01,000\nhello\n");
        Path video = make("subtitled.mp4", "-i", captions.toString(), "-f", "lavfi", "-i", "testsrc=size=320x240:rate=15:duration=2",
                "-map", "0:s", "-map", "1:v", "-c:s", "mov_text", "-c:v", "libx264", "-pix_fmt", "yuv420p");
        assertThat(new VideoProbe().durationMs(video.toString())).isBetween(1_950, 2_100);
    }

    @Test
    void aFileWithoutAFrameOrADurationIsUnusable() {
        for (String output : List.of("", "duration=3.0\n", measured(720, 1280, "N/A"), measured(720, 1280, "0"), measured(0, 0, "3.0"),
                measured(720, 1280, "99999999999"))) {
            assertThatThrownBy(() -> probe(output).durationMs("take.mp4")).isInstanceOf(VideoProbe.Unusable.class);
        }
        assertThatThrownBy(() -> new VideoProbe((command, timeout) -> { throw new Ffmpeg.ExitFailure(1); }).durationMs("take.mp4"))
                .isInstanceOf(VideoProbe.Unusable.class);
    }

    @Test
    void aProbeThatCouldNotRunIsNotTheVideosFault() {
        assertThatThrownBy(() -> new VideoProbe((command, timeout) -> { throw new IOException("ffmpeg probe timed out"); })
                .durationMs("take.mp4")).isInstanceOf(IllegalStateException.class).hasMessage("video probe failed");
        try {
            assertThatThrownBy(() -> new VideoProbe((command, timeout) -> { throw new InterruptedException(); })
                    .durationMs("take.mp4")).isInstanceOf(IllegalStateException.class).hasMessage("video probe interrupted");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void measuresRealFilesAndFindsTheirSoundTrack() throws Exception {
        VideoProbe probe = new VideoProbe();
        Path sound = make("sound.mp4", "-f", "lavfi", "-i", "testsrc=size=320x240:rate=15:duration=2",
                "-f", "lavfi", "-i", "sine=duration=2", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest");
        Path mute = make("mute.mov", "-f", "lavfi", "-i", "testsrc=size=320x240:rate=15:duration=2", "-c:v", "libx264", "-pix_fmt", "yuv420p");

        assertThat(probe.durationMs(sound.toString())).isBetween(1_950, 2_100);
        assertThat(probe.durationMs(mute.toString())).isEqualTo(2_000);
        assertThat(probe.hasAudio(sound)).isTrue();
        assertThat(probe.hasAudio(mute)).isFalse();
        Path empty = EmptySoundTrack.of(sound, directory.resolve("empty.mp4"));
        assertThat(probe.durationMs(empty.toString())).isBetween(1_950, 2_100);
        assertThat(probe.hasAudio(empty)).as("트랙은 있지만 표본이 없다").isFalse();
    }

    /** 리딩 녹음 코칭은 서버가 이은 WAV 를 같은 소리 확인으로 보낸다(reading.voice-coaching). */
    @Test
    void theJoinedReadingRecordingIsStillReadAsSound() throws Exception {
        Path wav = make("joined.wav", "-f", "lavfi", "-i", "sine=duration=1", "-ac", "1", "-ar", "16000");

        assertThat(new VideoProbe().hasAudio(wav)).isTrue();
        assertThat(new AudioSignalEvidence().hasSignal(wav)).isTrue();
        assertThatThrownBy(() -> new VideoProbe().durationMs(wav.toString())).isInstanceOf(VideoProbe.Unusable.class);
    }

    @Test
    void realFilesThatAreNotUsableVideosAreRejected() throws Exception {
        Path large = make("large.mp4", "-f", "lavfi", "-i", "color=c=gray:s=6000x3000:d=0.1", "-c:v", "libx264", "-preset", "ultrafast",
                "-pix_fmt", "yuv420p");
        Path text = Files.writeString(directory.resolve("text.mp4"), "not a video");

        for (Path file : List.of(large, text)) {
            assertThatThrownBy(() -> new VideoProbe().durationMs(file.toString())).isInstanceOf(VideoProbe.Unusable.class);
        }
        assertThatThrownBy(() -> new VideoProbe().hasAudio(text)).isInstanceOf(IllegalStateException.class)
                .hasMessage("audio track probe failed");
    }

    /** 큰 파일을 끝까지 읽지 않고 첫 소리 트랙의 첫 표본만 묻는다. */
    @Test
    void theSoundCheckReadsOnlyTheFirstSample() {
        List<List<String>> commands = new ArrayList<>();
        new VideoProbe((command, timeout) -> {
            commands.add(command);
            return "";
        }).hasAudio(Path.of("take.mp4"));
        assertThat(commands).singleElement().satisfies(command -> assertThat(command)
                .containsSubsequence("-i", "take.mp4", "-select_streams", "a:0", "-read_intervals", "%+#1", "-show_entries", "packet=stream_index"));
    }

    @Test
    void anInterruptedSoundCheckKeepsTheInterrupt() throws Exception {
        Path sound = make("interrupted.wav", "-f", "lavfi", "-i", "sine=duration=1");
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> new VideoProbe().hasAudio(sound)).isInstanceOf(IllegalStateException.class)
                    .hasMessage("audio track probe interrupted");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private static VideoProbe probe(String output) {
        return new VideoProbe((command, timeout) -> output);
    }

    private static String measured(int width, int height, String duration) {
        return "codec_type=video\nwidth=" + width + "\nheight=" + height + "\nduration=" + duration + "\n";
    }

    private Path make(String name, String... arguments) throws Exception {
        assumeTrue(ChildProcess.find("ffmpeg") != null && ChildProcess.find("ffprobe") != null, "ffmpeg/ffprobe 가 없다");
        Path output = directory.resolve(name);
        List<String> command = new ArrayList<>(List.of("ffmpeg", "-y"));
        command.addAll(List.of(arguments));
        command.add(output.toString());
        int exit = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor();
        assumeTrue(exit == 0 && Files.size(output) > 0, "ffmpeg 가 시험 파일을 만들지 못했다");
        return output;
    }
}
