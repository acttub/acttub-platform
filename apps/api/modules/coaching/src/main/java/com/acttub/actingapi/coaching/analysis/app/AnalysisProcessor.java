package com.acttub.actingapi.coaching.analysis.app;

import java.nio.file.Path;

@FunctionalInterface
public interface AnalysisProcessor {
    AnalysisResult analyze(Path videoPath, AnalysisContext context);

    /** 서버가 이미 받아 확인한 영상이라 파일을 다시 받지 않고 낼 수 있는 결과. 없으면 null 이고 워커가 받는다. */
    default AnalysisResult checked(AnalysisContext context) {
        return null;
    }
}
