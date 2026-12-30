package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.MemorizationStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code line_memorization} — (사람, 줄)마다 하나인 암기 표시 (reading.memorization).
 *
 * <p>행이 없으면 아직 표시하지 않은 줄이다. 회차를 지워도 남고 대본을 지우면 지운다.
 */
@Entity
@Table(name = "line_memorization")
class LineMemorizationEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID userId;

    @Column(nullable = false)
    public UUID lineId;

    @Convert(converter = MemorizationStatus.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public MemorizationStatus status;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant updatedAt;

    protected LineMemorizationEntity() {
    }

    LineMemorizationEntity(UUID id, UUID userId, UUID lineId, MemorizationStatus status) {
        super(id);
        this.userId = userId;
        this.lineId = lineId;
        this.status = status;
    }

}
