package com.acttub.actingapi.coaching.analysis.app;

import java.nio.file.Path;

@FunctionalInterface
public interface VideoCompressor {
    Path compress(Path videoPath);
}
