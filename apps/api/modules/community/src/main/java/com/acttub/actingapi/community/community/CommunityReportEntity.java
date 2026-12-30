package com.acttub.actingapi.community.community;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.ReportReason;
import com.acttub.actingapi.platform.schema.ReportStatus;
import com.acttub.actingapi.platform.schema.ReportTargetType;

@Entity
@Table(name = "community_reports")
class CommunityReportEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    UUID reporterId;

    @Convert(converter = ReportTargetType.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    ReportTargetType targetType;

    @Column(nullable = false)
    UUID targetId;

    @Convert(converter = ReportReason.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    ReportReason reason;

    String detail;

    @Convert(converter = ReportStatus.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    ReportStatus status;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    protected CommunityReportEntity() {
    }

    public CommunityReportEntity(UUID id, UUID reporterId, ReportTargetType targetType,
            UUID targetId, ReportReason reason, ReportStatus status) {
        this(id, reporterId, targetType, targetId, reason, null, status);
    }

    public CommunityReportEntity(UUID id, UUID reporterId, ReportTargetType targetType,
            UUID targetId, ReportReason reason, String detail, ReportStatus status) {
        super(id);
        this.reporterId = reporterId;
        this.targetType = targetType;
        this.targetId = targetId;
        this.reason = reason;
        this.detail = detail;
        this.status = status;
    }
}
