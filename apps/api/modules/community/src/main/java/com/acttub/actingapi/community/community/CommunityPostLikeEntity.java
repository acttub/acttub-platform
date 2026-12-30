package com.acttub.actingapi.community.community;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;

@Entity
@Table(name = "community_post_likes")
class CommunityPostLikeEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    UUID postId;

    @Column(nullable = false)
    UUID userId;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    protected CommunityPostLikeEntity() {
    }

    public CommunityPostLikeEntity(UUID id, UUID postId, UUID userId) {
        super(id);
        this.postId = postId;
        this.userId = userId;
    }
}
