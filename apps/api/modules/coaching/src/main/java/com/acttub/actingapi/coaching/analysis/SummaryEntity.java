package com.acttub.actingapi.coaching.analysis;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "summaries")
class SummaryEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    UUID sessionId;

    @Column(nullable = false)
    String model;

    @Column(nullable = false)
    boolean wasCompressed;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    JsonNode raw;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    JsonNode observationsJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    JsonNode uncertaintiesJson;

    protected SummaryEntity() {
    }

    public SummaryEntity(UUID id, UUID sessionId, String model, JsonNode raw, JsonNode observations,
            JsonNode uncertainties) {
        this(id, sessionId, model, false, raw, observations, uncertainties);
    }

    public SummaryEntity(UUID id, UUID sessionId, String model, boolean wasCompressed,
            JsonNode raw, JsonNode observations, JsonNode uncertainties) {
        super(id);
        this.sessionId = sessionId;
        this.model = model;
        this.wasCompressed = wasCompressed;
        this.raw = raw;
        this.observationsJson = observations;
        this.uncertaintiesJson = uncertainties;
    }
}
