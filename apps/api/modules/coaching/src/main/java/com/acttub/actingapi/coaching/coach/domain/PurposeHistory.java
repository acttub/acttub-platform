package com.acttub.actingapi.coaching.coach.domain;

import java.util.List;

/**
 * 목적별 코칭 상태에서 한 번 읽은 지난 흐름. 다음 응답을 정할 때 쓰는 칸만 담는다. 숫자 칸이 없거나 숫자가 아니면 0이다.
 *
 * @param step 지금 단계의 순번(목적의 단계 목록 밖이면 정할 때 목록 안으로 맞춘다)
 * @param stays 지금 단계에 머문 응답 수
 * @param dontKnows 배우가 "잘 모르겠어요"라고 한 수
 * @param another "다른 것도 봐 주세요"로 다른 곳을 본 수
 * @param questions 코치가 물은 수
 * @param cells 인물 카드 칸을 채우러 간 수
 * @param filledCells 인물 카드에 채운 칸 수
 * @param lines 받아 적은 대사의 글. 글이 아닌 칸은 빈 문자열이다
 * @param resumedAt 대화를 다시 연 때의 코치 응답 수(SOMA-782). 다시 열지 않았으면 -1
 */
public record PurposeHistory(int step, int stays, int dontKnows, int another, int questions, int cells, int filledCells,
        List<String> lines, int resumedAt) {
    public PurposeHistory {
        lines = List.copyOf(lines);
    }
}
