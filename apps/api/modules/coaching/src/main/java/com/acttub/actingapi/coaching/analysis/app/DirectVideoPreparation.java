package com.acttub.actingapi.coaching.analysis.app;

import java.nio.file.Path;
import java.util.List;
import com.acttub.actingapi.integration.observation.ObservationPack;

/**
 * 올린 영상의 분석 작업을 끝낸다. AI 분석은 하지 않는다 — 코치가 원본 영상을 직접 본다.
 *
 * <p>내려받은 원본은 코치에게도 넘겨 첫 질문용 영상 준비를 미리 시작하게 한다(SOMA-780). 넘기기는 결과에 영향을 주지 않는다.
 */
public final class DirectVideoPreparation implements AnalysisProcessor {
    private final DirectVideoWarmup warmup;

    public DirectVideoPreparation(DirectVideoWarmup warmup) {
        this.warmup = warmup == null ? DirectVideoWarmup.NONE : warmup;
    }

    @Override
    public AnalysisResult analyze(Path path, AnalysisContext context) {
        try {
            warmup.warm(context, path);
        } catch (RuntimeException ignored) {
            // 미리 올리기는 덤이다. 실패해도 첫 질문이 지금처럼 직접 올린다.
        }
        return result(context.durationMs());
    }

    @Override
    public AnalysisResult checked(AnalysisContext context) {
        Integer duration = warmup.checkedDuration(context);
        return duration == null ? null : result(duration);
    }

    private static AnalysisResult result(Integer durationMs) {
        return new AnalysisResult(new ObservationPack("", List.of(), List.of()), false, durationMs);
    }
}
