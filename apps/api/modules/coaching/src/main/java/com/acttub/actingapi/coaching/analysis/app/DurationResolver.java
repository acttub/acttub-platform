package com.acttub.actingapi.coaching.analysis.app;

import java.nio.file.Path;

/** 내려받은 영상의 실제 길이. 풀거나 모델에 보내기 전에 부른다 — 쓸 수 없는 영상이 여기서 걸린다. */
@FunctionalInterface
public interface DurationResolver {
    /**
     * @return 밀리초, 0 보다 크다
     * @throws UnsupportedMediaError 영상이 아니거나 화면이 너무 크거나 너무 길어서 다시 해도 분석할 수 없다
     */
    int durationMs(Path videoPath);
}
