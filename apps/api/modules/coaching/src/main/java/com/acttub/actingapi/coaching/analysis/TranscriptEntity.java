package com.acttub.actingapi.coaching.analysis;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "transcripts")
class TranscriptEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    UUID sessionId;

    @Column(nullable = false)
    int ord;

    @Column(nullable = false)
    String text;

    protected TranscriptEntity() {
    }

    public TranscriptEntity(UUID id, UUID sessionId, int ord, String text) {
        super(id);
        this.sessionId = sessionId;
        this.ord = ord;
        this.text = text;
    }
}
