package com.acttub.actingapi.reading.reading.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 원문과 다르게 말한 대사 하나 (reading.session) — 구간 안에서 결과가 {@code unmatched} 인 줄이다. 완료 화면·전체 보기·
 * 회차 상세가 이것으로 원문의 다른 어절을 칠하고 아래에 말한 것을 보인다. 말한 것이 없는 줄(기기가 결과만 보냄)은
 * {@code said} 가 {@code null} 이고 어절에 표시가 없다.
 *
 * @param dialogueNo 대본 안 대사 번호(1부터)
 * @param words 원문 어절 전부, 순서대로
 */
public record DifferentLine(UUID lineId, int dialogueNo, String said, List<WordDiff.Word> words) {

    /** 구간 안 대사 줄 하나. */
    public record Dialogue(UUID lineId, int dialogueNo, String text) {
    }

    /**
     * 한 번에 견주는 글자 수 곱의 합 상한. 1,000자짜리 대사 스무 줄이고, 보통 회차는 이 백분의 일도 쓰지 않는다. 회차를 볼 때마다 견주므로
     * 넘는 줄은 어절에 표시하지 않고 말한 것만 준다.
     */
    static final long COMPARE_MAX = 20L * LineMatch.INPUT_MAX * LineMatch.INPUT_MAX;

    /** @param range 구간 안 대사 줄, 줄 순서 */
    public static List<DifferentLine> of(List<Dialogue> range, List<LineResult> results) {
        Map<UUID, LineResult> byLine = results.stream().collect(Collectors.toMap(LineResult::lineId, Function.identity()));
        List<DifferentLine> out = new ArrayList<>();
        long compared = 0;
        for (Dialogue line : range) {
            LineResult result = byLine.get(line.lineId());
            if (result == null || !LineResult.UNMATCHED.equals(result.outcome())) {
                continue;
            }
            compared += result.said() == null ? 0 : (long) line.text().length() * result.said().length();
            List<WordDiff.Word> words = result.said() == null || compared > COMPARE_MAX
                    ? WordDiff.plain(line.text())
                    : WordDiff.diff(line.text(), result.said());
            out.add(new DifferentLine(line.lineId(), line.dialogueNo(), result.said(), words));
        }
        return out;
    }
}
