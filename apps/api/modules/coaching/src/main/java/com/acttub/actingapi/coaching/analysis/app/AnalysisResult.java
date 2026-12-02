package com.acttub.actingapi.coaching.analysis.app;

import com.acttub.actingapi.integration.observation.ObservationPack;

public record AnalysisResult(ObservationPack observationPack, boolean wasCompressed, int durationMs) {
}
