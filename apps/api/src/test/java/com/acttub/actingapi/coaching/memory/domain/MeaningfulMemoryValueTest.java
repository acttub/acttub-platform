package com.acttub.actingapi.coaching.memory.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 다음 연습에 가져갈 내용이 없는 값만 버린다 (SOMA-795). 누구의 말인지는 모델이 적은 출처로 가린다. */
class MeaningfulMemoryValueTest {

    @Test
    void valuesThatRepeatAChosenItemAreRejected() {
        // 2026-10-22 운영 기억에 실제로 있던 값.
        assertThat(MeaningfulMemoryValue.problem(
                "복합적인 감정을 소리 지르지 않고 표현하는 가운데, 표현과 표정에서 막히는 지점을 골랐다."))
                .contains("화면 선택을 설명함");
        assertThat(MeaningfulMemoryValue.problem("배우가 고른 막히는 지점은 감정 표현이다")).isPresent();
    }

    @Test
    void tooShortOrAbsentValuesAreRejected() {
        assertThat(MeaningfulMemoryValue.problem("합격")).contains("너무 짧음");
        assertThat(MeaningfulMemoryValue.problem("네")).contains("너무 짧음");
        assertThat(MeaningfulMemoryValue.problem("이번에는 특정되지 않았다")).contains("없다는 말");
        assertThat(MeaningfulMemoryValue.problem("없음 (배우가 적지 않음)")).isPresent();
    }

    @Test
    void valuesAboutTheActorPassEvenWithWordsTheAppAlsoUses() {
        for (String value : new String[] {
                "화면에서 시선이 자꾸 아래로 떨어진다", "버튼을 만지작거리며 시선을 피한다",
                "화면에서 어떻게 보이는지 알려 주길 바란다", "지적이고 차가운 인물로 보이기", "코치의 인정을 받아 주전이 되는 것",
                "감정이 드러나지 않았으면 한다", "아버지에게 인정받고 싶은 마음을 숨긴 채 버틴다", "복수하기",
                "코치가 방법을 바로 알려 주길 바란다(\"어떻게 해요?\")", "답이 짧고 존댓말이며 직설적인 평가를 바란다",
                "일부러 한 선택: 끝 대사를 낮게 눌렀다(\"화를 참는 거예요\")"}) {
            assertThat(MeaningfulMemoryValue.problem(value)).as(value).isEmpty();
        }
    }
}
