package com.acttub.actingapi.account.consent;

import com.acttub.actingapi.platform.schema.*;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "user_consents")
class UserConsentEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    UUID userId;

    @Column(nullable = false)
    UUID documentId;

    @Convert(converter = ConsentAction.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    ConsentAction action;

    @Column(nullable = false, updatable = false)
    Instant occurredAt;

    protected UserConsentEntity() {
    }

    public UserConsentEntity(
            UUID id,
            UUID userId,
            UUID documentId,
            ConsentAction action,
            Instant occurredAt) {
        super(id);
        this.userId = userId;
        this.documentId = documentId;
        this.action = action;
        this.occurredAt = occurredAt;
    }
}
