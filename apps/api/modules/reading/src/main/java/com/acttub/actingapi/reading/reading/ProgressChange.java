package com.acttub.actingapi.reading.reading;

import java.util.List;
import java.util.UUID;

/**
 * @param currentLineId {@code null} 이면 위치는 그대로 둔다
 * @param elapsedSeconds {@code null} 이면 시간은 그대로 둔다
 * @param lineResults 줄마다 하나. 같은 줄이 여럿이면 마지막 것만 남긴다
 * @param complete 구간 끝을 지났다 — completed, ended_at, 위치 NULL
 */
public record ProgressChange(
        long progressSeq, UUID currentLineId, Integer elapsedSeconds, List<LineReport> lineResults, boolean complete) {
    public ProgressChange {
        lineResults = LineReport.lastOfEachLine(lineResults);
    }
}
