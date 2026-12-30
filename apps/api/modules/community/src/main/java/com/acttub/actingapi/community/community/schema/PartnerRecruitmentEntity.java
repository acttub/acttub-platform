package com.acttub.actingapi.community.community.schema;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import jakarta.persistence.*;

/** {@code community_partner_recruitments} 행 하나. 글 하나에 하나이고 기본키가 글 id 다(V126). */
@Entity
@Table(name = "community_partner_recruitments")
public class PartnerRecruitmentEntity {

    @Id
    @Column(name = "post_id", nullable = false)
    UUID postId;

    @Column(name = "roles", nullable = false)
    String roles;

    @Column(name = "time_slots", nullable = false)
    String timeSlots;

    @Column(name = "practice_mode", nullable = false)
    String practiceMode;

    @Column(name = "status", nullable = false)
    String status;

    @Column(name = "closed_at")
    Instant closedAt;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    protected PartnerRecruitmentEntity() {
    }

    public PartnerRecruitmentEntity(UUID postId, String roles, String timeSlots, String practiceMode) {
        this.postId = postId;
        this.roles = roles;
        this.timeSlots = timeSlots;
        this.practiceMode = practiceMode;
        this.status = "open";
    }

    public UUID getPostId() {
        return postId;
    }

    public String getRoles() {
        return roles;
    }

    public String getTimeSlots() {
        return timeSlots;
    }

    public String getPracticeMode() {
        return practiceMode;
    }

    public String getStatus() {
        return status;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    /**
     * 모집 중이면 마감한다. 이미 마감했으면 그대로 둔다. DB 의 timestamptz 는 마이크로초까지라, 처음 마감한 응답과 다시 읽은 값이
     * 같도록 미리 자른다.
     */
    public void close(Instant now) {
        if ("open".equals(status)) {
            status = "closed";
            closedAt = now.truncatedTo(ChronoUnit.MICROS);
        }
    }
}
