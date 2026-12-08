package com.acttub.actingapi.coaching.analysis.app;

import java.nio.file.Path;

@FunctionalInterface
public interface AnalysisProcessor {
    AnalysisResult analyze(Path videoPath, AnalysisContext context);
}
