package com.acttub.actingapi.coaching.analysis.app;

import java.nio.file.Path;

@FunctionalInterface
public interface DurationResolver {
    int durationMs(Path videoPath, Integer declaredDurationMs);
}
