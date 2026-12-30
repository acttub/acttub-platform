package com.acttub.actingapi.platform.schema;

import jakarta.persistence.Converter;

/** 지운 챌린지 AI 리포트가 남긴 행의 상태. 새 행은 생기지 않는다. */
public enum EntryAiReportStatus implements PgEnum {
    PENDING("pending"), READY("ready"), FAILED("failed");
    private final String value;
    EntryAiReportStatus(String value) { this.value = value; }
    @Override public String dbValue() { return value; }
    @Converter(autoApply = false)
    public static class JpaConverter extends PgEnumConverter<EntryAiReportStatus> {
        public JpaConverter() { super(EntryAiReportStatus.class); }
    }
}
