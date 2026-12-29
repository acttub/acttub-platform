package com.acttub.actingapi.community.challenge;
import java.time.Instant;
import java.util.UUID;
import com.acttub.actingapi.platform.schema.*;
import jakarta.persistence.*;

@Entity
@Table(name="entry_likes")
class EntryLikeEntity extends AppGeneratedUuidEntity {
    @Column(nullable = false)
    public UUID entryId;
    @Column(nullable = false)
    public UUID userId;
    @Column(nullable = false)
    public Instant createdAt;

    protected EntryLikeEntity() { }
}
