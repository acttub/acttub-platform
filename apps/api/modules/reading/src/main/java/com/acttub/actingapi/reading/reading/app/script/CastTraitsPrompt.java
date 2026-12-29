package com.acttub.actingapi.reading.reading.app.script;

/** 배역의 성별과 나이대를 묻는 지시문 (reading.cast 「자동 목소리」, {@link com.acttub.actingapi.reading.reading.domain.script.LateCastTraits}). */
public final class CastTraitsPrompt {
    private static final String TASK = """
            대본에서 배역마다 처음 나오기 직전 줄, 그 배역의 첫 대사들과 바로 앞 줄, 그 배역 이름이 든 지문을 「## 배역 이름」 아래 "줄번호<TAB>화자: 대사" 또는 "줄번호<TAB>[지문] 글"로 받는다.
            받은 배역마다 한 줄씩 "이름<TAB>성별<TAB>나이대" 형식으로만 답한다. 이름은 「##」 뒤 표기 그대로 쓴다. 설명 없이 결과 줄만.
            - 등장 지문(「남자 목소리」「노인이 들어온다」), 다른 인물이 그 배역을 부르는 말, 그 배역의 말투(「~구먼」「~하오」)를 근거로 삼는다.""";

    /**
     * 성별·나이대 규칙. 성별을 비우면 앱이 남은 쪽 성별·차례로 목소리를 골라 반대 성별이 붙곤 했다
     * (2026-11-27: 최근 14일 배역 4,656개 중 55%가 성별 모름, 리딩 평가 「AI 음성이 성별이 왔다갔다」, 11/25 QA 「민수 여성·지은 남성」).
     * 그래서 대본 근거가 없을 때는 성별이 분명한 한국어 이름에 한해 이름으로 정한다.
     */
    private static final String TRAITS = """
            - 성별: m=남자, f=여자. 나이대: child=어린이, young=10대~20대, adult=30~50대, senior=노년.
            - 지문·등장인물 소개·다른 인물이 그 배역을 부르는 말(형·누나·아저씨·할머니·엄마 등)처럼 대본에 근거가 있으면 그것을 먼저 따른다.
            - 근거가 없어도 성별 칸은 한국어 이름이 한쪽 성별로 흔히 쓰이는 이름이면 이름으로 정한다(예: 민수·철수·준호·동혁=m, 지은·수진·은정·민지=f). 지민·유진·하늘처럼 두 성별에 다 쓰이는 이름, 외국 이름, 역할 이름(의사·친구1·A)은 비운다. 나이대는 이름으로 짐작하지 않는다. 알 수 없으면 그 칸을 비운다.""";

    public static final String INSTRUCTIONS = TASK + "\n" + TRAITS;

    private CastTraitsPrompt() {
    }
}
