package com.acttub.actingapi.coaching.coach.domain;

import java.util.List;

/**
 * 연습 루프 상태 칸에서 한 번 읽은 지난 흐름. 코치 응답마다 남긴 상태 칸(첫 응답은 빈 칸)과 대화를 다시 연 시점이다.
 *
 * @param statuses 코치 응답 차례의 상태 칸. 글이 아닌 칸은 빈 문자열이다
 * @param resumedAt 대화를 다시 연 때의 코치 응답 수(SOMA-782). 다시 열지 않았으면 -1
 */
public record LoopHistory(List<String> statuses, int resumedAt) {
    /** 상태 칸이 없는 대화. */
    public static final LoopHistory EMPTY = new LoopHistory(List.of(), -1);

    public LoopHistory {
        statuses = List.copyOf(statuses);
    }

    /** {@code i}번째 코치 응답(0부터)의 상태 칸. 없으면 빈 문자열. */
    public String status(int i) {
        return i >= 0 && i < statuses.size() ? statuses.get(i) : "";
    }
}
