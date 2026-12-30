package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "reading_voice_cache")
class ReadingVoiceCacheEntity {
    @Id String hash;
    String model;
    String voice;
    String stage;
    int byteSize;
    Instant createdAt;

    protected ReadingVoiceCacheEntity() {
    }
}
