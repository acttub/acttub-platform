package com.acttub.actingapi.reading.reading.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LineResultTest {
    private static final UUID FIRST = UUID.randomUUID();
    private static final UUID SECOND = UUID.randomUUID();
    private static final Map<UUID, String> TEXTS = Map.of(FIRST, "여기 있을 줄 알았어.", SECOND, "그럼 다 달라져.");

    @Test
    @DisplayName("reading.session: 말한 것을 보낸 줄은 서버가 원문과 비교한다 — 통과는 passed·0, 미달은 unmatched·1 이고 같은 말을 다시 보내도 같다")
    void saidIsJudgedOnceAndResendingConverges() {
        List<LineReport> reports = List.of(
                new LineReport.Said(FIRST, "여기 있을 줄 알았어"),
                new LineReport.Said(SECOND, "전혀 다른 말이야 이건"));

        List<LineResult> once = LineResult.merge(List.of(), reports, TEXTS, LineResult.compare(reports, TEXTS));
        List<LineResult> twice = LineResult.merge(once, reports, TEXTS, Map.of());

        assertThat(once).containsExactly(
                new LineResult(FIRST, "passed", 0, "여기 있을 줄 알았어"),
                new LineResult(SECOND, "unmatched", 1, "전혀 다른 말이야 이건"));
        assertThat(twice).isEqualTo(once);
    }

    @Test
    @DisplayName("reading.session: 말한 것이 결과보다 이긴다. 무발화·1,000자 초과는 넣지 않아 저장된 결과가 남는다. 결과만 보낸 줄은 말한 것이 없다")
    void saidWinsAndUnjudgedSpeechLeavesTheStoredResult() {
        List<LineResult> stored = List.of(new LineResult(FIRST, "unmatched", 1, "전혀 다른 말"));

        assertThat(merge(stored, new LineReport.Said(FIRST, "  ..."))).isEqualTo(stored);
        assertThat(merge(stored, new LineReport.Said(FIRST, "가".repeat(1001)))).isEqualTo(stored);
        assertThat(merge(stored, new LineReport.Reported(FIRST, "skipped", 0)))
                .containsExactly(new LineResult(FIRST, "skipped", 0, null));
        assertThat(merge(stored, new LineReport.Reported(SECOND, "passed", 2)))
                .containsExactly(stored.getFirst(), new LineResult(SECOND, "passed", 2, null));
    }

    @Test
    @DisplayName("reading.session: 미리 견준 결과를 쓰되, 견준 뒤 원문이 바뀐 줄은 바뀐 원문으로 다시 견준다")
    void aLineChangedAfterTheComparisonIsComparedAgain() {
        List<LineReport> reports = List.of(new LineReport.Said(FIRST, "여기 있을 줄 알았어"));
        Map<LineResult.Pair, LineMatch.Result> compared = LineResult.compare(reports, TEXTS);

        assertThat(LineResult.merge(List.of(), reports, Map.of(FIRST, "전혀 다른 말이야 이건"), compared))
                .containsExactly(new LineResult(FIRST, "unmatched", 1, "여기 있을 줄 알았어"));
        LineResult.Pair pair = compared.keySet().iterator().next();
        assertThat(LineResult.merge(List.of(), reports, TEXTS, Map.of(pair, LineMatch.Result.MISS)))
                .as("원문이 그대로면 다시 견주지 않는다").containsExactly(new LineResult(FIRST, "unmatched", 1, "여기 있을 줄 알았어"));
    }

    @Test
    @DisplayName("reading.session: 같은 줄이 여럿이면 마지막 것 하나만 남고 순서는 처음 나타난 순서다")
    void onlyTheLastReportOfALineRemains() {
        LineReport last = new LineReport.Said(FIRST, "나중");
        LineReport other = new LineReport.Reported(SECOND, "skipped", 0);
        assertThat(LineReport.lastOfEachLine(List.of(new LineReport.Said(FIRST, "먼저"), other, last))).containsExactly(last, other);
    }

    private static List<LineResult> merge(List<LineResult> stored, LineReport report) {
        return LineResult.merge(stored, List.of(report), TEXTS, Map.of());
    }
}
