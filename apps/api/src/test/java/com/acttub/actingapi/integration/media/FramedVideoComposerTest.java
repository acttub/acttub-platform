package com.acttub.actingapi.integration.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 틀 씌우기 합성 (challenge.entry 공유 프레임, SOMA-1156). 명령의 모양은 늘 보고, 진짜 합성은 ffmpeg 가 있을 때만 본다. */
class FramedVideoComposerTest {
    @TempDir Path dir;

    @Test void theCommandCoversTheWindowLaysTheFrameOnTopAndKeepsTheSound() {
        var composer = new FramedVideoComposer((command, timeout) -> { }, new VideoProbe(), "ffmpeg");
        List<String> command = composer.command(Path.of("in.mp4"), true, Path.of("frame.png"), 1080, 1920,
                new int[] {90, 228, 900, 1206}, Path.of("out.mp4"));
        String filter = command.get(command.indexOf("-filter_complex") + 1);
        assertThat(filter).contains("[0:v]crop='min(iw,4*ih)':'min(ih,4*iw)':exact=1,scale=900:1206:force_original_aspect_ratio=increase,crop=900:1206");
        assertThat(filter).contains("overlay=90:228:shortest=1").contains("[base][1:v]overlay=0:0,format=yuv420p");
        assertThat(command).containsSubsequence("-loop", "1", "-i", "frame.png");
        assertThat(command).contains("color=c=black:s=1080x1920:r=30");
        assertThat(command).containsSubsequence("-map", "[out]", "-map", "0:a:0?", "-map_metadata", "-1");
        assertThat(command).containsSubsequence("-c:v", "libx264").containsSubsequence("-pix_fmt", "yuv420p")
                .containsSubsequence("-c:a", "aac").containsSubsequence("-movflags", "+faststart");
        assertThat(command.getLast()).isEqualTo("out.mp4");
        List<String> withoutSound = composer.command(Path.of("in.mp4"), false, Path.of("frame.png"), 1080, 1920,
                new int[] {90, 228, 900, 1206}, Path.of("out.mp4"));
        assertThat(withoutSound.get(withoutSound.indexOf("-filter_complex") + 1)).contains("[base][1:v]overlay=0:0:shortest=1,format=yuv420p");
        assertThat(withoutSound).containsSubsequence("-map", "[out]", "-map_metadata", "-1").doesNotContain("0:a:0?");
    }

    /** 하나뿐인 ffmpeg 자리를 참여 영상(60초까지)에 필요한 만큼만 쥔다. */
    @Test void theFramedVideoGivesUpAfterFiveMinutes() throws Exception {
        List<java.time.Duration> timeouts = new java.util.ArrayList<>();
        var composer = new FramedVideoComposer((command, timeout) -> {
            timeouts.add(timeout);
            java.nio.file.Files.writeString(Path.of(command.getLast()), "framed");
        }, new VideoProbe((command, timeout) -> "1\n"), "ffmpeg");
        composer.compose(dir.resolve("source.mp4"), dir.resolve("frame.png"), 1080, 1920, new int[] {90, 228, 900, 1206});
        assertThat(timeouts).containsExactly(java.time.Duration.ofMinutes(5));
    }

    @Test void aStillFromAUrlHasAReadTimeout() {
        var composer = new FramedVideoComposer((command, timeout) -> { }, new VideoProbe(), "ffmpeg");
        Path png = Path.of("still.png");
        assertThat(composer.stillCommand("https://bucket/v.mp4?sig", png)).containsSubsequence("-rw_timeout", "15000000", "-ss")
                .containsSubsequence("-protocol_whitelist", "https,tls,tcp", "-i", "https://bucket/v.mp4?sig");
        assertThat(composer.stillCommand("/tmp/v.mp4", png)).doesNotContain("-rw_timeout");
    }

    @Test void aStillThatFailsOrIsEmptyIsAnIoFailureAndLeavesNoFile() {
        List<Path> outputs = new java.util.ArrayList<>();
        for (Exception failure : new Exception[] {new java.io.IOException("ffmpeg share frame timed out"), new Exception("other"), null}) {
            var composer = new FramedVideoComposer((command, timeout) -> {
                outputs.add(Path.of(command.getLast()));
                assertThat(timeout).isEqualTo(java.time.Duration.ofSeconds(30));
                if (failure != null) throw failure;
            }, new VideoProbe(), "ffmpeg");
            assertThatThrownBy(() -> composer.still("/tmp/v.mp4")).isInstanceOf(java.io.IOException.class);
        }
        assertThat(outputs).hasSize(3).allSatisfy(output -> assertThat(output).doesNotExist());
    }

    @Test void withoutFfmpegNothingRuns() {
        var composer = new FramedVideoComposer((command, timeout) -> { }, new VideoProbe(), null);
        assertThat(composer.available()).isFalse();
        assertThatThrownBy(() -> composer.compose(dir.resolve("a"), dir.resolve("b"), 1080, 1920, new int[] {0, 0, 2, 2}))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test void composesATenEightyByNineteenTwentyVideoWithTheOriginalSoundAndLength() throws Exception {
        assumeTrue(ffmpegAvailable(), "ffmpeg 가 없어 건너뛴다");
        Path source = dir.resolve("source.mp4");
        assumeTrue(run("ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=320x240:rate=30:duration=2",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=2", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac",
                "-shortest", source.toString()) == 0, "ffmpeg 가 시험 영상을 만들지 못해 건너뛴다");
        Path overlay = dir.resolve("frame.png");
        BufferedImage frame = new BufferedImage(1080, 1920, BufferedImage.TYPE_INT_ARGB);
        ImageIO.write(frame, "png", overlay.toFile());
        var composer = new FramedVideoComposer();
        Path out = composer.compose(source, overlay, 1080, 1920, new int[] {90, 228, 900, 1206});
        String probe = output("ffprobe", "-v", "error", "-show_entries", "stream=codec_name,width,height,pix_fmt",
                "-show_entries", "format=duration", "-of", "compact", out.toString());
        assertThat(probe).contains("codec_name=h264|width=1080|height=1920|pix_fmt=yuv420p").contains("codec_name=aac");
        double duration = Double.parseDouble(probe.replaceAll("(?s).*format\\|duration=([0-9.]+).*", "$1"));
        assertThat(duration).isBetween(1.9, 2.2);
        BufferedImage still = ImageIO.read(new ByteArrayInputStream(composer.still(out.toString())));
        assertThat(still.getWidth()).isEqualTo(1080);
    }

    /** 소리가 없으면(표본이 없는 트랙도) 영상이 끝날 때, 소리가 영상보다 길면 마지막 장면을 남긴 채 소리가 끝날 때 끝난다. */
    @Test void aFramedVideoEndsWithTheSoundOrWithTheVideoWhenThereIsNone() throws Exception {
        assumeTrue(ffmpegAvailable(), "ffmpeg 가 없어 건너뛴다");
        Path overlay = dir.resolve("frame.png");
        ImageIO.write(new BufferedImage(360, 640, BufferedImage.TYPE_INT_ARGB), "png", overlay.toFile());
        Path mute = dir.resolve("mute.mp4");
        Path longSound = dir.resolve("long.mp4");
        assumeTrue(run("ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=320x240:rate=30:duration=1", "-c:v", "libx264",
                "-pix_fmt", "yuv420p", mute.toString()) == 0 && run("ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i",
                "testsrc=size=320x240:rate=30:duration=1", "-f", "lavfi", "-i", "sine=duration=2", "-c:v", "libx264", "-pix_fmt", "yuv420p",
                "-c:a", "aac", longSound.toString()) == 0, "ffmpeg 가 시험 영상을 만들지 못해 건너뛴다");
        // 끝나지 않는 합성은 5분을 기다리지 않고 멈춘다.
        var composer = new FramedVideoComposer((command, timeout) ->
                Ffmpeg.process("share frame").run(command, java.time.Duration.ofSeconds(30)), new VideoProbe(), "ffmpeg");

        Path framedMute = composer.compose(mute, overlay, 360, 640, new int[] {30, 76, 300, 402});
        Path framedEmpty = composer.compose(EmptySoundTrack.of(longSound, dir.resolve("empty.mp4")), overlay, 360, 640,
                new int[] {30, 76, 300, 402});
        Path framedLong = composer.compose(longSound, overlay, 360, 640, new int[] {30, 76, 300, 402});

        assertThat(new VideoProbe().durationMs(framedMute.toString())).isBetween(950, 1_100);
        assertThat(new VideoProbe().hasAudio(framedMute)).isFalse();
        assertThat(new VideoProbe().durationMs(framedEmpty.toString())).isBetween(950, 1_100);
        assertThat(new VideoProbe().durationMs(framedLong.toString())).isBetween(1_950, 2_100);
    }

    @Test void aStillOfAHugeVideoIsShrunkOnBothSides() throws Exception {
        assumeTrue(ffmpegAvailable(), "ffmpeg 가 없어 건너뛴다");
        assertThat(stillSize("3840x2160")).containsExactly(1280, 720);
        assertThat(stillSize("640x4096")).containsExactly(400, 2560);
    }

    private int[] stillSize(String size) throws Exception {
        Path source = dir.resolve(size + ".mp4");
        assumeTrue(run("ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=" + size + ":rate=10:duration=1",
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", source.toString()) == 0, "ffmpeg 가 시험 영상을 만들지 못해 건너뛴다");
        BufferedImage still = ImageIO.read(new ByteArrayInputStream(new FramedVideoComposer().still(source.toString())));
        return new int[] {still.getWidth(), still.getHeight()};
    }

    private static boolean ffmpegAvailable() {
        try {
            return run("ffmpeg", "-version") == 0 && run("ffprobe", "-version") == 0;
        } catch (Exception missing) {
            return false;
        }
    }

    private static int run(String... command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            return -1;
        }
        return process.exitValue();
    }

    private static String output(String... command) throws Exception {
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor(60, TimeUnit.SECONDS);
        return out;
    }
}
