package com.acttub.actingapi.community.community;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;

@Entity
@Table(name = "community_anonymous_aliases")
class CommunityAnonymousAliasEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    UUID postId;

    @Column(nullable = false)
    UUID userId;

    @Column(nullable = false)
    int ordinal;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    protected CommunityAnonymousAliasEntity() {
    }

    public CommunityAnonymousAliasEntity(UUID id, UUID postId, UUID userId, int ordinal) {
        super(id);
        this.postId = postId;
        this.userId = userId;
        this.ordinal = ordinal;
    }
}
