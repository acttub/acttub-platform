package com.acttub.actingapi.platform.observability;

/** 모델을 부르는 자리. 이름이 그대로 기록의 이름이 되므로 바꾸면 지난 기록과 갈린다. */
public enum LlmStep {
    /** 영상을 보고 관찰을 낸다 (Gemini). */
    OBSERVATION("observation", LlmFeature.PRACTICE_ANALYZE),
    /** 소리에서 대사를 받아쓴다 (Gemini). */
    TRANSCRIPTION("transcription", LlmFeature.PRACTICE_ANALYZE),
    /** 코치의 첫 응답. */
    COACH_TURN("coach.turn", LlmFeature.PRACTICE_COACH),
    COACH_ROUTE("coach.route", LlmFeature.PRACTICE_COACH),
    /** 배우에 대해 적어 둘 것을 뽑는다. */
    MEMORY_EXTRACTION("memory.extraction", LlmFeature.PRACTICE_MEMORY),
    /**
     * 나눈 대본에서 성별을 모르는 배역만 그 배역의 대목으로 묻는다 (reading.cast, SOMA-937). 연습 회차가 없는 자리라 기록을 묶는 열쇠
     * ({@code LlmCall.practiceSessionId})에 그 작업({@code ai_jobs}) id 를 넣는다.
     */
    SCRIPT_CAST("script.cast", LlmFeature.READING_CAST),
    /** 노트의 「대사별로 본 것」(SOMA-900). 묶는 열쇠는 연습 회차 id 다. */
    LINE_NOTE("note.line", LlmFeature.PRACTICE_NOTE),
    /** 찍을 대사 같이 만들기(SOMA-721). 계량만 보낸다({@link LlmFeature#recordsContent()}). */
    SCRIPT_COCREATE("script.cocreate", LlmFeature.READING_COCREATE),
    /** 고품질 목소리 한 줄(cloud-voice.md). 계량만 보내고, 사용량은 글자 수·UTF-8 바이트 수다. */
    VOICE("voice", LlmFeature.READING_CLOUD_VOICE),
    /** 공개 참여작 AI 검사와 얼굴 검사 보충(SOMA-907). 계량만 보낸다. */
    CHALLENGE_MODERATION("challenge.moderation", LlmFeature.CHALLENGE_REPORT);

    private final String spanName;
    private final LlmFeature feature;

    LlmStep(String spanName, LlmFeature feature) {
        this.spanName = spanName;
        this.feature = feature;
    }

    public String spanName() {
        return spanName;
    }

    /** 이 자리가 속한 제품 기능. 기록에 기능 이름으로 달린다. */
    public LlmFeature feature() {
        return feature;
    }
}
