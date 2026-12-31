package com.acttub.actingapi.community.community;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;

@Entity
@Table(name = "community_blocks")
class CommunityBlockEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    UUID blockerId;

    @Column(nullable = false)
    UUID blockedId;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    protected CommunityBlockEntity() {
    }

    public CommunityBlockEntity(UUID id, UUID blockerId, UUID blockedId) {
        super(id);
        this.blockerId = blockerId;
        this.blockedId = blockedId;
    }
}
