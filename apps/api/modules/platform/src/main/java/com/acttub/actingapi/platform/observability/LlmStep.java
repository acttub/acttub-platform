package com.acttub.actingapi.platform.observability;

/**
 * 모델을 부르는 자리. 이름이 그대로 기록의 이름이 되므로 바꾸면 지난 기록과 갈린다.
 *
 * <p><b>코치의 1차와 재생성을 따로 두는 것이 이 목록의 핵심이다.</b> 둘은 같은 메서드를
 * 부르지만 뜻이 다르다 — 재생성은 1차 응답이 서버 검증에 걸렸다는 뜻이고, 그 비율이 곧
 * 품질 지표다. 지금은 둘이 원장({@code external_operations}) 한 행에 묻혀 사후에 셀
 * 방법이 없다.
 */
public enum LlmStep {
    /** 영상을 보고 관찰을 낸다 (Gemini). */
    OBSERVATION("observation", LlmFeature.PRACTICE_ANALYZE),
    /** 소리에서 대사를 받아쓴다 (Gemini). */
    TRANSCRIPTION("transcription", LlmFeature.PRACTICE_ANALYZE),
    /** 코치의 첫 응답. */
    COACH_TURN("coach.turn", LlmFeature.PRACTICE_COACH),
    COACH_ROUTE("coach.route", LlmFeature.PRACTICE_COACH),
    /** 1차 응답이 검증에 걸려 다시 낸 응답. */
    COACH_REGENERATION("coach.regeneration", LlmFeature.PRACTICE_COACH),
    /** 연습 노트. */
    REPORT("report", LlmFeature.PRACTICE_NOTE),
    /** 배우에 대해 적어 둘 것을 뽑는다. */
    MEMORY_EXTRACTION("memory.extraction", LlmFeature.PRACTICE_MEMORY),
    /**
     * 대본 글을 배역·대사로 나눈다 (reading.script). 연습 회차가 없는 자리라 기록을 묶는 열쇠
     * ({@code LlmCall.practiceSessionId})에 나누기 작업({@code ai_jobs}) id 를 넣는다.
     */
    SCRIPT_SPLIT("script.split", LlmFeature.READING_SCRIPT),
    /** 나누기 전에 글자마다 띄어진 줄의 띄어쓰기를 고친다 (reading.script). 묶는 열쇠는 {@link #SCRIPT_SPLIT} 처럼 작업 id 다. */
    SCRIPT_SPACING("script.spacing", LlmFeature.READING_SCRIPT),
    /** 나눈 뒤 외국 글자가 든 대사의 말과 소리 낼 글을 받는다 (reading.script 「줄별 말」, SOMA-751). 묶는 열쇠는 작업 id 다. */
    SCRIPT_LANGUAGE("script.language", LlmFeature.READING_SCRIPT),
    /** 나눈 뒤 성별을 모르는 배역만 그 배역의 대목으로 다시 묻는다 (reading.cast, SOMA-937). 묶는 열쇠는 작업 id 다. */
    SCRIPT_CAST("script.cast", LlmFeature.READING_CAST),
    /**
     * 줄마다 Jev 에 종류·화자를 묻는 두 번째 의견과 「말하는 글인가」 문지기 (reading.script, SOMA-1019). 줄마다가 아니라 작업당 한 건으로 합쳐 남긴다.
     * 묶는 열쇠는 작업 id 다.
     */
    SCRIPT_REVIEW("script.review", LlmFeature.READING_SCRIPT),
    /** 배역 후보가 기존 역할인지 Jev 에 묻는다 (reading.script, SOMA-1019). 작업당 한 건이고 묶는 열쇠는 작업 id 다. */
    SCRIPT_SAME_SPEAKER("script.same-speaker", LlmFeature.READING_SCRIPT),
    /** 배우 일지(practice.journal). 묶는 열쇠는 연습 회차 id 다. */
    JOURNAL("journal", LlmFeature.PRACTICE_JOURNAL),
    /** 노트의 「대사별로 본 것」(SOMA-900). 묶는 열쇠는 연습 회차 id 다. */
    LINE_NOTE("note.line", LlmFeature.PRACTICE_NOTE),
    /** 찍을 대사 같이 만들기(SOMA-721). 계량만 보낸다({@link LlmFeature#recordsContent()}). */
    SCRIPT_COCREATE("script.cocreate", LlmFeature.READING_COCREATE),
    /** 액티한테 질문하기(SOMA-1423). 계량만 보낸다({@link LlmFeature#recordsContent()}). */
    ACTI_CHAT("acti-chat", LlmFeature.READING_ACTI_CHAT),
    /** 고품질 목소리 한 줄(cloud-voice.md). 계량만 보내고, 사용량은 글자 수·UTF-8 바이트 수다. */
    VOICE("voice", LlmFeature.READING_CLOUD_VOICE),
    /** 챌린지 AI 리포트(challenge.ai-report). 계량만 보낸다. */
    CHALLENGE_AI_REPORT("challenge.ai-report", LlmFeature.CHALLENGE_AI_REPORT),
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
