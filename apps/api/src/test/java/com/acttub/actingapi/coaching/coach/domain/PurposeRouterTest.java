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

    /** SOMA-1291: 연습할 대본·대사가 없다는 말. 운영에서 나온 말과, 대본이 없다는 뜻이 아닌 말. */
    @Test void noScriptReadsOnlyALackOfScript() {
        for (String said : new String[] {"아직 대본이 없어요", "대본이 없어요", "대사가 없어요", "대본을 어디서 골라", "대본 없어요",
                "대본이 아직 없어요", "대본 어디서 구해요?", "연습할 대본이 하나도 없어요", "대본을 아직 못 구했어요", "작품을 어떻게 골라요?"}) {
            assertThat(PurposeRouter.noScript(said)).as(said).isTrue();
        }
        for (String said : new String[] {"대사가 없어지는 느낌이에요", "상대 대사가 없어서 혼자 해요", "상대방 대사가 없어요", "대사가 없는 장면이에요",
                "대본은 있어요", "대사를 어디서 끊어야 할지 모르겠어요", "대본이 없는 게 아니라 외우기가 힘들어요", "대사 없이 몸으로만 해요",
                "대사가 입에 안 붙어요", "잘 모르겠어요", "", null}) {
            assertThat(PurposeRouter.noScript(said)).as(String.valueOf(said)).isFalse();
        }
    }
}
