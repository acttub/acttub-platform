package com.acttub.actingapi.community.community;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import jakarta.persistence.*;

/** {@code community_partner_recruitments} 행 하나. 글 하나에 하나이고 기본키가 글 id 다(V126). */
@Entity
@Table(name = "community_partner_recruitments")
class PartnerRecruitmentEntity {

    @Id
    @Column(nullable = false)
    public UUID postId;

    @Column(nullable = false)
    public String roles;

    @Column(nullable = false)
    public String timeSlots;

    @Column(nullable = false)
    public String practiceMode;

    @Column(nullable = false)
    public String status;

    public Instant closedAt;

    @Column(nullable = false, insertable = false, updatable = false)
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
