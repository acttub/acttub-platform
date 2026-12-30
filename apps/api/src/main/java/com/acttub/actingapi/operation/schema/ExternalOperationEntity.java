package com.acttub.actingapi.operation.schema;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.OperationKind;
import com.acttub.actingapi.platform.schema.OperationStatus;
import tools.jackson.databind.JsonNode;
import jakarta.persistence.*;
import jakarta.validation.constraints.Pattern;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "external_operations")
public class ExternalOperationEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    UUID sessionId;

    @Column(nullable = false)
    UUID userId;

    @Column(nullable = false)
    UUID requestId;

    @Convert(converter = OperationKind.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    OperationKind kind;

    @Convert(converter = OperationStatus.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    OperationStatus status;

    @Column(nullable = false)
    int attemptCount;

    @Pattern(regexp = "[0-9a-f]{64}")
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, columnDefinition = "char(64)")
    String requestFingerprint;

    UUID leaseToken;

    Instant leaseExpiresAt;

    String errorCode;

    @Column(columnDefinition = "text")
    String lastFailureClassification;

    Instant waitingSince;

    Instant executionStartedAt;

    Instant monitoringUpdatedAt;

    UUID monitoringLeaseToken;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    JsonNode responsePayload;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant updatedAt;

    protected ExternalOperationEntity() {
    }

    public ExternalOperationEntity(UUID id, UUID sessionId, UUID userId, UUID requestId,
            OperationKind kind, OperationStatus status, String fingerprint) {
        super(id);
        this.sessionId = sessionId;
        this.userId = userId;
        this.requestId = requestId;
        this.kind = kind;
        this.status = status;
        this.requestFingerprint = fingerprint;
    }
}
