package com.acttub.actingapi.coaching.analysis.adapter.media;

import java.nio.file.Path;

import com.acttub.actingapi.coaching.analysis.app.DurationResolver;
import com.acttub.actingapi.coaching.analysis.app.UnsupportedMediaError;
import com.acttub.actingapi.integration.media.VideoProbe;
import com.acttub.actingapi.library.video.domain.VideoRules;

/** 분석할 영상을 {@link VideoProbe} 로 잰다. 쓸 수 없는 영상은 분석을 최종 실패로 닫고, 재지 못한 것은 다시 시도한다. */
public final class VideoDurationProbe implements DurationResolver {
    /** 기기가 적은 길이와 파일에서 잰 길이는 인코더가 앞뒤에 붙이는 조각만큼 다르다. 그 차이로 거절하지 않게 봐주는 만큼. */
    static final int DURATION_SLACK_MS = 5_000;

    private final VideoProbe probe;

    public VideoDurationProbe() {
        this(new VideoProbe());
    }

    VideoDurationProbe(VideoProbe probe) {
        this.probe = probe;
    }

    @Override
    public int durationMs(Path videoPath) {
        try {
            int measured = probe.durationMs(videoPath.toString());
            if (measured > VideoRules.DURATION_MAX_MS + DURATION_SLACK_MS) {
                throw new UnsupportedMediaError("video is too long");
            }
            return measured;
        } catch (VideoProbe.Unusable unusable) {
            throw new UnsupportedMediaError(unusable.getMessage(), unusable);
        }
    }
}
