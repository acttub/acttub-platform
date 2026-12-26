package com.acttub.actingapi.platform.observability;

/**
 * 모델 호출이 속한 제품 기능(SOMA-1331). 값은 기능 스펙 id(docs/specs/README.md 기능 표)다 — 기능별 원가를 이 이름으로 묶어 본다.
 *
 * <p>{@link #recordsContent()} 는 개인정보 수집·이용 동의 4항과 처리방침 7-1항이 AI 호출 기록(Langfuse)에 남긴다고 적은
 * 기능인가다. 아니면 입력·출력·회원 번호·묶는 열쇠 없이 계량(모델·사용량·시간·기능·Pro 여부)만 보낸다. 고지에 기능을 더한
 * 새 버전을 내면 여기서 그 기능을 바꾼다.
 */
public enum LlmFeature {
    PRACTICE_ANALYZE("practice.analyze", true),
    PRACTICE_COACH("practice.coach", true),
    PRACTICE_NOTE("practice.note", true),
    PRACTICE_JOURNAL("practice.journal", true),
    PRACTICE_MEMORY("practice.memory", true),
    READING_SCRIPT("reading.script", true),
    READING_CAST("reading.cast", true),
    READING_COCREATE("reading.cocreate", false),
    READING_ACTI_CHAT("reading.acti-chat", false),
    READING_CLOUD_VOICE("reading.cloud-voice", false),
    CHALLENGE_AI_REPORT("challenge.ai-report", false),
    /** 공개 참여작 AI 검사(SOMA-907). 스펙은 신고(challenge.report)에 있다. */
    CHALLENGE_REPORT("challenge.report", false);

    private final String id;
    private final boolean recordsContent;

    LlmFeature(String id, boolean recordsContent) {
        this.id = id;
        this.recordsContent = recordsContent;
    }

    public String id() {
        return id;
    }

    public boolean recordsContent() {
        return recordsContent;
    }

    /** 스펙 영역(practice·reading·challenge). Langfuse 기록의 이름이 된다. */
    public String area() {
        return id.substring(0, id.indexOf('.'));
    }
}
