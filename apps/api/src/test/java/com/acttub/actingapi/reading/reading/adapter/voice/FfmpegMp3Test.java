package com.acttub.actingapi.reading.reading.adapter.voice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/** 실제 ffmpeg 로 mp3 를 만들고 푼다. CI api 잡에는 ffmpeg 가 있다. */
class FfmpegMp3Test {

    @Test
    void anMp3BecomesTwentyFourKilohertzMonoSixteenBitPcm() throws Exception {
        byte[] mp3 = mp3("sine=frequency=440:sample_rate=44100:duration=1");
        assertThat(mp3).hasSizeGreaterThan(1_000);
        byte[] pcm = FfmpegMp3.decode(mp3);
        // 1초 = 24,000 표본 × 2바이트. mp3 는 앞뒤에 조금 덧붙는다.
        assertThat(pcm.length % 2).isZero();
        assertThat(pcm.length).isBetween(46_000, 52_000);
        assertThat(peak(pcm)).as("소리가 들어 있다(lavfi sine 의 기본 진폭은 1/8)").isGreaterThan(1_000);
    }

    @Test
    void bytesThatAreNotAudioFail() {
        assertThatThrownBy(() -> FfmpegMp3.decode("not audio at all".getBytes()))
                .isInstanceOf(IllegalStateException.class);
    }

    private static byte[] mp3(String source) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(List.of("ffmpeg", "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i", source,
                "-ac", "2", "-c:a", "libmp3lame", "-b:a", "64k", "-f", "mp3", "pipe:1"))
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        byte[] out = process.getInputStream().readAllBytes();
        assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
        return out;
    }

    private static int peak(byte[] pcm) {
        ByteBuffer samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int peak = 0;
        while (samples.remaining() >= 2) peak = Math.max(peak, Math.abs(samples.getShort()));
        return peak;
    }
}
