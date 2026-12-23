package com.acttub.actingapi.platform.schema;

import jakarta.persistence.Converter;

/** 알림 사건 여섯 — 챌린지 넷, 게시판 둘(글에 댓글, 댓글에 답글). */
public enum NotificationKind implements PgEnum {
    ENTRY_LIKED("entry_liked"), ENTRY_COMMENTED("entry_commented"), CHALLENGE_ENDED("challenge_ended"), ENTRY_AI_REPORT_READY("entry_ai_report_ready"),
    POST_COMMENTED("post_commented"), COMMENT_REPLIED("comment_replied");
    private final String value;
    NotificationKind(String value) { this.value = value; }
    @Override public String dbValue() { return value; }
    @Converter(autoApply = false)
    public static class JpaConverter extends PgEnumConverter<NotificationKind> {
        public JpaConverter() { super(NotificationKind.class); }
    }
}
