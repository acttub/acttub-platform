package com.acttub.actingapi.notification.push;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

/** 개인화 연습 알림을 보낸 기록(V47). 선점(HQL insert … on conflict do nothing)과 종류별 횟수·최근 문구 조회가 이 매핑으로 읽고 쓴다. */
@Entity @Table(name = "practice_reminder_sends") @IdClass(PracticeReminderSendId.class)
class PracticeReminderSendEntity {
    @Id @Column(nullable = false) private UUID userId;
    @Id @Column(nullable = false) private LocalDate day;
    @Id @Column(nullable = false) private String slot;
    @Column(nullable = false) private String kind;
    @Column(nullable = false) private int skippedDays;
    @Column(nullable = false) private String templateId;
    @Column(nullable = false, insertable = false, updatable = false) private Instant sentAt;
    private UUID conversationId;

    protected PracticeReminderSendEntity() { }
}
