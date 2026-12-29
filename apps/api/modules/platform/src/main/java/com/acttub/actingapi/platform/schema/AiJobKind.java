package com.acttub.actingapi.platform.schema;

/**
 * {@code ai_jobs.kind} 의 값 — 비동기 AI 요청의 종류 (practice.analyze, practice.memory, reading.script
 * 「나누기 작업」, 지운 챌린지 AI 리포트의 옛 작업).
 *
 * <p><b>넷뿐이다.</b> 설문 전송·정리 장부는 AI 요청이 아니라 여기 넣지 않는다. 옛 {@link OperationKind} 는
 * 코치 시작·답·리포트까지 다섯이고 옛 테이블이 계속 쓴다.
 *
 * <p>값 이름은 DB CHECK 값이자 API 값이다. 한쪽만 고치면 {@code ValueCheckCatalogIT} 가 잡는다.
 */
public enum AiJobKind implements PgEnum {
    /** 영상 분석. 대상은 회차다. */
    ANALYZE("analyze"),
    /** 배우 기억 갱신. 대상은 회차이고 예약 시점의 기억 세대를 함께 든다. */
    MEMORY_UPDATE("memory_update"),
    /** 지운 챌린지 AI 리포트의 옛 작업. 대상은 참여작이고 새 작업은 생기지 않는다. */
    CHALLENGE_REPORT("challenge_report"),
    /** 나눈 대본에서 배역의 성별을 묻는다. 대상은 나누기 요청({@code script_imports})이다. */
    SCRIPT_SPLIT("script_split");

    private final String dbValue;

    AiJobKind(String dbValue) {
        this.dbValue = dbValue;
    }

    @Override
    public String dbValue() {
        return dbValue;
    }
}
