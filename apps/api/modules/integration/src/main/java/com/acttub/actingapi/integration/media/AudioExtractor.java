package com.acttub.actingapi.integration.media;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** 영상이나 녹음에서 16kHz 모노 PCM WAV를 추출한다. 반환한 파일은 호출자가 지운다. */
public final class AudioExtractor {
    static final Duration TIMEOUT = Duration.ofSeconds(120);
    private final Ffmpeg.CommandRunner runner;

    public AudioExtractor() {
        this(Ffmpeg.process("audio extraction"));
    }

    AudioExtractor(Ffmpeg.CommandRunner runner) {
        this.runner = runner;
    }

    /** @param longest 뽑을 소리의 상한. 뒤는 버린다({@link Ffmpeg#resampled}) */
    public Path extract(Path source, Duration longest) {
        try {
            return Ffmpeg.produce(runner, FfmpegLock.BACKGROUND_WAIT, TIMEOUT, source, "acttub-speech-", ".wav", output -> Ffmpeg.command(
                    // 남은 소리가 하나도 없으면 머리만 있는 WAV 를 내지 않고 실패로 끝낸다.
                    List.of("ffmpeg", "-y", "-abort_on", "empty_output"), Ffmpeg.video(source.toString()),
                    List.of("-vn", "-af", Ffmpeg.resampled(longest), "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le",
                            "-threads", "1", output.toString())), "ffmpeg produced empty audio");
        } catch (Exception exception) {
            throw new IllegalStateException("audio extraction failed", exception);
        }
    }
}
