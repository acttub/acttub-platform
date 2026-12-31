package com.acttub.actingapi.community.challenge;
import java.time.Instant;
import java.util.UUID;
import com.acttub.actingapi.platform.schema.*;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name="entry_ai_reports")
class EntryAiReportEntity extends AppGeneratedUuidEntity {
    @Column(nullable = false)
    public UUID entryId;
    @Column(nullable = false)
    public UUID userId;
    @Column(nullable = false)
    public UUID jobId;
    @Convert(converter=EntryAiReportStatus.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public EntryAiReportStatus status;
    @Column(nullable = true)
    public String model;
    @Column(nullable = false)
    public int formatVersion;
    @Column(nullable = false)
    public int attemptCount;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = true, columnDefinition = "jsonb")
    public tools.jackson.databind.JsonNode result;
    @Column(nullable = false)
    public Instant requestedAt;
    @Column(nullable = true)
    public Instant completedAt;
    @Column(nullable = true)
    public Instant purgedAt;

    protected EntryAiReportEntity() { }
}
