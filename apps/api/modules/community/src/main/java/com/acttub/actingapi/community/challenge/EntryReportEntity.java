package com.acttub.actingapi.community.challenge;
import java.time.Instant;
import java.util.UUID;
import com.acttub.actingapi.platform.schema.*;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name="entry_reports")
class EntryReportEntity extends AppGeneratedUuidEntity {
    @Convert(converter=EntryReportTarget.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public EntryReportTarget targetType;
    @Column(nullable = false)
    public UUID targetId;
    /** 사람 신고만 갖는다. AI 신고(source='ai')는 비어 있다. */
    @Column(nullable = true)
    public UUID reporterId;
    @Column(nullable = false, columnDefinition = "text")
    private String source;
    @Convert(converter=EntryReportReason.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public EntryReportReason reason;
    @Column(nullable = true)
    public String note;
    @Convert(converter=EntryReportStatus.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public EntryReportStatus status;
    @Convert(converter=EntryReportResolution.JpaConverter.class)
    @Column(nullable = true, columnDefinition = "text")
    public EntryReportResolution resolution;
    @Column(nullable = true)
    public String reviewedBy;
    @Column(nullable = true)
    public Instant reviewedAt;
    @Column(nullable = true)
    public String resolutionNote;
    @Column(nullable = false)
    public int targetVersion;
    @Column(nullable = true)
    public String targetText;
    @Column(nullable = false)
    public UUID requestId;
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, columnDefinition = "char(64)")
    public String requestFingerprint;
    @Column(nullable = false)
    public Instant createdAt;

    protected EntryReportEntity() { }
}
