package com.acttub.actingapi.coaching.practice;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

public final class PracticeSessionDtos {
    private PracticeSessionDtos() {
    }

    record ObservationItem(BigInteger startMs, BigInteger endMs, String label, BigDecimal confidence) {
    }

    public record ObservationPackResponse(UUID summaryId, List<ObservationItem> observations,
            List<String> uncertainties) {
    }

    static ObservationPackResponse observationPack(ObservationPack pack) {
        return new ObservationPackResponse(
                pack.summaryId(),
                pack.observations().stream()
                        .map(item -> new ObservationItem(
                                item.startMs(),
                                item.endMs(),
                                item.label(),
                                item.confidence()))
                        .toList(),
                List.copyOf(pack.uncertainties()));
    }
    public record VideoRecordRange(long startMs, long endMs) { }

    public record VideoRecordLimit(long startMs, long endMs, String description) { }

    public record VideoRecordSummaryResponse(@Schema(_const = "acttub.video_record_summary.v1") String schemaVersion,
            UUID recordId, int recordVersion, long durationMs,
            @Schema(allowableValues = {"ready", "partial"}) String status, List<VideoRecordRange> processedRanges,
            List<VideoRecordRange> missingRanges, List<String> observedScene, List<String> spokenContent,
            List<VideoRecordLimit> limitations) { }

    static VideoRecordSummaryResponse videoRecord(VideoRecordSummary record) {
        return new VideoRecordSummaryResponse("acttub.video_record_summary.v1", record.recordId(), record.recordVersion(),
                record.durationMs(), record.status(),
                record.processedRanges().stream().map(r -> new VideoRecordRange(r.startMs(), r.endMs())).toList(),
                record.missingRanges().stream().map(r -> new VideoRecordRange(r.startMs(), r.endMs())).toList(),
                record.observedScene(), record.spokenContent(),
                record.limitations().stream().map(l -> new VideoRecordLimit(l.startMs(), l.endMs(), l.description())).toList());
    }

}
