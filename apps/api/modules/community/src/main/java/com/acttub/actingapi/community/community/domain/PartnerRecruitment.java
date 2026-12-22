package com.acttub.actingapi.community.community.domain;

import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

/**
 * 연습 파트너 모집 글에 붙는 모집 정보(SOMA-1309). 글에 이 행이 있어야 모집 글이다 — 제목·본문의 단어로 가르지 않는다.
 *
 * @param roles 필요한 역할(예: "여자 주인공 상대역")
 * @param timeSlots 가능한 시간대(예: "평일 저녁 8시 이후")
 * @param practiceMode {@code online}·{@code in_person}·{@code either}
 * @param status {@code open}(모집 중)·{@code closed}(마감)
 * @param closedAt 마감한 시각. 모집 중이면 {@code null}
 */
public record PartnerRecruitment(
        UUID postId,
        String roles,
        String timeSlots,
        String practiceMode,
        String status,
        OffsetDateTime closedAt) {

    public static final String OPEN = "open";
    public static final String CLOSED = "closed";
    public static final Set<String> PRACTICE_MODES = Set.of("online", "in_person", "either");
    public static final int FIELD_MAX = 100;

    public boolean isOpen() {
        return OPEN.equals(status);
    }
}
