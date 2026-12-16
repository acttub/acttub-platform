package com.acttub.actingapi.reading.reading.schema;

import java.time.Instant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "reading_voice_cache")
public class ReadingVoiceCacheEntity {
    @Id @Column(name = "hash") String hash;
    @Column(name = "model") String model;
    @Column(name = "voice") String voice;
    @Column(name = "stage") String stage;
    @Column(name = "byte_size") int byteSize;
    @Column(name = "created_at") Instant createdAt;
    protected ReadingVoiceCacheEntity() {}
}
