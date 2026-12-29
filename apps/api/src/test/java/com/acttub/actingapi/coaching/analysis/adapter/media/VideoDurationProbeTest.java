package com.acttub.actingapi.coaching.analysis.adapter.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;

import com.acttub.actingapi.coaching.analysis.app.UnsupportedMediaError;
import com.acttub.actingapi.integration.media.Ffmpeg;
import com.acttub.actingapi.integration.media.VideoProbe;
import org.junit.jupiter.api.Test;

/** practice.analyze: 쓸 수 없는 영상은 분석을 닫고, 재지 못한 것은 다시 시도하게 둔다. */
class VideoDurationProbeTest {
    private static final Path TAKE = Path.of("take.video");

    @Test
    void returnsTheMeasuredDuration() {
        assertThat(probe((command, timeout) -> "codec_type=video\nwidth=720\nheight=1280\nduration=1.234500\n").durationMs(TAKE)).isEqualTo(1234);
    }

    @Test
    void aVideoLongerThanTheLimitAndItsSlackIsUnsupportedMedia() {
        assertThat(probe(lasting("300.000000")).durationMs(TAKE)).isEqualTo(300_000);
        assertThat(probe(lasting("305.000000")).durationMs(TAKE)).isEqualTo(305_000);
        assertThatThrownBy(() -> probe(lasting("305.001000")).durationMs(TAKE))
                .isInstanceOf(UnsupportedMediaError.class).hasMessage("video is too long");
    }

    private static VideoProbe.Runner lasting(String seconds) {
        return (command, timeout) -> "codec_type=video\nwidth=720\nheight=1280\nduration=" + seconds + "\n";
    }

    @Test
    void anUnusableVideoIsUnsupportedMedia() {
        assertThatThrownBy(() -> probe((command, timeout) -> { throw new Ffmpeg.ExitFailure(1); }).durationMs(TAKE))
                .isInstanceOf(UnsupportedMediaError.class);
    }

    @Test
    void aFailedMeasurementIsNotUnsupportedMedia() {
        assertThatThrownBy(() -> probe((command, timeout) -> { throw new IOException("ffmpeg probe timed out"); }).durationMs(TAKE))
                .isInstanceOf(IllegalStateException.class);
    }

    private static VideoDurationProbe probe(VideoProbe.Runner runner) {
        return new VideoDurationProbe(new VideoProbe(runner));
    }
}
