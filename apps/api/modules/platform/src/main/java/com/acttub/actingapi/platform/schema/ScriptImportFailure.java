package com.acttub.actingapi.platform.schema;

/**
 * {@code script_imports.failure} 의 값 — 글에서 대본을 만들지 못한 이유 (reading.script).
 *
 * <p>값 이름은 DB CHECK 값이자 API 값이다. 한쪽만 고치면 {@code ValueCheckCatalogIT} 가 잡는다.
 */
public enum ScriptImportFailure implements PgEnum {
    /** 배역과 대사가 있는 글이 아니다 — 소설·기사·목록. */
    NOT_SCRIPT("not_script"),
    /** 나눴더니 말하는 배역이 하나도 없다. */
    NO_CHARACTERS("no_characters"),
    /** 나눈 결과의 줄 본문 총량이 대본 한도(100,000자)를 넘는다. */
    SCRIPT_TOO_LONG("script_too_long"),
    /** 저장할 때 대본 수 한도에 걸렸다. 접수만 하던 때 남은 요청에만 있다 — 지금은 요청이 422 로 끝난다. */
    SCRIPT_LIMIT("script_limit"),
    /** 나누기가 이 글에서 깨졌거나 시간 상한을 넘었거나 끝을 적지 못했거나, 저장할 수 없는 글자가 있다. */
    FAILED("failed");

    private final String dbValue;

    ScriptImportFailure(String dbValue) {
        this.dbValue = dbValue;
    }

    @Override
    public String dbValue() {
        return dbValue;
    }
}
