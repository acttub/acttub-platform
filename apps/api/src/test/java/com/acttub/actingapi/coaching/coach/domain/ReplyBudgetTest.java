package com.acttub.actingapi.coaching.coach.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 코치 응답 상한의 셈마다 경계 양쪽. 자리마다 쓰는 모습은 coach app 의 FreeCoachReplyLimitTest·DirectVideoCoachTest 가 본다. */
class ReplyBudgetTest {
    static final ReplyBudget PRO = ReplyBudget.threeLayers(0);
    static final ReplyBudget FREE = ReplyBudget.threeLayers(8);

    @Test
    @DisplayName("무료 상한은 배우 답 + 1이고 기본 상한보다 작을 때만 걸린다")
    void theFreeCapLowersOnlyBelowTheStandardLimit() {
        assertThat(ReplyBudget.freeCapOf(7)).isEqualTo(8);
        assertThat(ReplyBudget.freeCapOf(1)).isEqualTo(2);
        assertThat(ReplyBudget.freeCapOf(0)).isZero();
        assertThat(ReplyBudget.freeCapOf(-1)).isZero();
        assertThat(PRO.last()).isEqualTo(24);
        assertThat(FREE.last()).isEqualTo(8);
        assertThat(ReplyBudget.threeLayers(23).last()).isEqualTo(23);
        assertThat(ReplyBudget.threeLayers(25).last()).isEqualTo(24);
        assertThat(ReplyBudget.threeLayers(23).freeCapped()).isTrue();
        assertThat(ReplyBudget.threeLayers(24).freeCapped()).isFalse();
        assertThat(PRO.freeCapped()).isFalse();
    }

    @Test
    @DisplayName("응답 번호로 보면 상한 번째가 채우고 상한 − 1번째부터 정리한다. 지금까지 응답 수로 보면 상한 − 1이면 이번에 닫는다")
    void theLimitByReplyNumberAndByRepliesSoFar() {
        assertThat(PRO.filledBy(23)).isFalse();
        assertThat(PRO.filledBy(24)).isTrue();
        assertThat(PRO.wrapsAt(22)).isFalse();
        assertThat(PRO.wrapsAt(23)).isTrue();
        assertThat(PRO.closesAfter(22)).isFalse();
        assertThat(PRO.closesAfter(23)).isTrue();
        assertThat(FREE.filledBy(7)).isFalse();
        assertThat(FREE.filledBy(8)).isTrue();
        assertThat(FREE.wrapsAt(6)).isFalse();
        assertThat(FREE.wrapsAt(7)).isTrue();
        assertThat(FREE.closesAfter(6)).isFalse();
        assertThat(FREE.closesAfter(7)).isTrue();
    }

    @Test
    @DisplayName("다시 열기는 상한까지 두 번이 안 남거나 무료 상한으로 닫혔으면 막는다")
    void resumingNeedsTwoRepliesLeft() {
        assertThat(PRO.blocksResume(21, false)).isFalse();
        assertThat(PRO.blocksResume(22, false)).isTrue();
        assertThat(PRO.blocksResume(3, true)).as("Pro 는 상한 사유로 닫혀도 연다").isFalse();
        assertThat(FREE.blocksResume(5, false)).isFalse();
        assertThat(FREE.blocksResume(6, false)).isTrue();
        assertThat(FREE.blocksResume(3, true)).isTrue();
    }

    @Test
    @DisplayName("목적별 코칭은 응답 8번 뒤에 정리한다. 무료 상한은 9보다 작을 때만 처음부터 세고, 기본 상한은 다시 연 시점부터 센다")
    void thePurposeLoopWrapsAtNine() {
        assertThat(PRO.purposeWraps(7, -1)).isFalse();
        assertThat(PRO.purposeWraps(8, -1)).isTrue();
        assertThat(PRO.purposeWraps(12, 5)).isFalse();
        assertThat(PRO.purposeWraps(13, 5)).isTrue();
        assertThat(FREE.purposeWraps(6, -1)).isFalse();
        assertThat(FREE.purposeWraps(7, -1)).isTrue();
        assertThat(FREE.purposeWraps(7, 5)).as("다시 연 대화도 무료 상한은 처음부터 센다").isTrue();
        assertThat(ReplyBudget.threeLayers(9).purposeWraps(7, -1)).isFalse();
        assertThat(ReplyBudget.threeLayers(9).purposeWraps(8, 5)).as("무료 상한이 9면 기본 상한처럼 센다").isFalse();
    }

    @Test
    @DisplayName("화면 상한: 목적별은 9 + 다시 연 시점, 정리 뒤 연습 루프는 코치 응답 수 + 1, 모두 상한 안에서")
    void theDisplayedLimits() {
        assertThat(PRO.purposeShown(-1)).isEqualTo(9);
        assertThat(PRO.purposeShown(3)).isEqualTo(12);
        assertThat(PRO.purposeShown(20)).isEqualTo(24);
        assertThat(FREE.purposeShown(3)).isEqualTo(8);
        assertThat(PRO.closingShown(22)).isEqualTo(23);
        assertThat(PRO.closingShown(23)).isEqualTo(24);
        assertThat(PRO.closingShown(24)).isEqualTo(24);
        assertThat(FREE.closingShown(7)).isEqualTo(8);
        assertThat(FREE.closingShown(8)).isEqualTo(8);
    }
}
