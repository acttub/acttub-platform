package com.acttub.actingapi.community.community;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code community_post_images}(V87) — 게시판 글 사진의 올리기 장부. 올릴 자리를 만들 때 넣고, 글에 붙이면 {@code post_id}·
 * {@code sort_order} 를 채운다. 붙은 행은 순서와 올림 시각이 있어야 한다(CHECK).
 */
@Entity
@Table(name = "community_post_images")
class CommunityPostImageEntity extends AppGeneratedUuidEntity {

    public UUID postId;

    @Column(nullable = false, updatable = false)
    public UUID uploaderId;

    @Column(nullable = false)
    public String objectKey;

    @Column(nullable = false, updatable = false)
    public String mimeType;

    @Column(nullable = false, updatable = false)
    public long sizeBytes;

    Integer sortOrder;

    @Column(nullable = false, updatable = false)
    Instant createdAt;

    @Column(nullable = false, updatable = false)
    public Instant expiresAt;

    public Instant uploadedAt;

    protected CommunityPostImageEntity() {
    }

    /** 아직 글에 붙지 않고 올라오지 않은 행. */
    public CommunityPostImageEntity(UUID id, UUID uploaderId, String objectKey, String mimeType, long sizeBytes,
            Instant createdAt, Instant expiresAt) {
        super(id);
        this.uploaderId = uploaderId;
        this.objectKey = objectKey;
        this.mimeType = mimeType;
        this.sizeBytes = sizeBytes;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

}
