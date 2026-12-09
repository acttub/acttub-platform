package com.acttub.actingapi.coaching.coach.domain;

import static org.assertj.core.api.Assertions.assertThat;


import org.junit.jupiter.api.Test;

/** 목적별 코칭(SOMA-719): 단계표, 버튼 판정, 숨은 칸 걷기, 화면 값. 모델을 부르지 않는다. */
class PurposeLoopTest {
    static final PracticeLoopRouter.Classified ANSWERED = new PracticeLoopRouter.Classified(PracticeLoopRouter.Kind.ANSWER, false, "model");

    @Test void eachPurposeHasItsOwnSteps() {
        assertThat(PurposeRouter.Purpose.EVALUATE.steps).containsExactly("card", "method", "wrap");
        assertThat(PurposeRouter.Purpose.STUCK.steps).containsExactly("reason", "line", "seen", "method", "wrap");
        assertThat(PurposeRouter.Purpose.CHARACTER.steps).containsExactly("view", "cell", "wrap");
        assertThat(PurposeRouter.Purpose.of(" stuck ")).isEqualTo(PurposeRouter.Purpose.STUCK);
        assertThat(PurposeRouter.Purpose.of("worry")).isNull();
    }
}
