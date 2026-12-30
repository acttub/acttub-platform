package com.acttub.actingapi.community.community.schema;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.ContentStatus;

@Entity
@Table(name = "community_posts")
public class CommunityPostEntity extends AppGeneratedUuidEntity {

    @Column(name = "category_id", nullable = false)
    UUID categoryId;

    @Column(name = "author_id", nullable = false)
    UUID authorId;

    @Column(name = "title", nullable = false)
    String title;

    @Column(name = "body", nullable = false)
    String body;

    @Column(name = "anonymous", nullable = false)
    boolean anonymous;

    @Column(name = "challenge_id")
    UUID challengeId;

    @Convert(converter = ContentStatus.JpaConverter.class)
    @Column(name = "status", nullable = false, columnDefinition = "text")
    ContentStatus status;

    @Column(name = "like_count", nullable = false)
    int likeCount;

    @Column(name = "comment_count", nullable = false)
    int commentCount;

    @Column(name = "view_count", nullable = false)
    int viewCount;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    @Column(name = "updated_at", nullable = false, insertable = false, updatable = false)
    Instant updatedAt;

    protected CommunityPostEntity() {
    }

    public CommunityPostEntity(UUID id, UUID categoryId, UUID authorId, String title, String body,
            ContentStatus status) {
        this(id, categoryId, authorId, title, body, false, status);
    }

    public CommunityPostEntity(UUID id, UUID categoryId, UUID authorId, String title, String body,
            boolean anonymous, ContentStatus status) {
        this(id, categoryId, authorId, title, body, anonymous, null, status);
    }

    public CommunityPostEntity(UUID id, UUID categoryId, UUID authorId, String title, String body,
            boolean anonymous, UUID challengeId, ContentStatus status) {
        super(id);
        this.challengeId = challengeId;
        this.categoryId = categoryId;
        this.authorId = authorId;
        this.title = title;
        this.body = body;
        this.anonymous = anonymous;
        this.status = status;
    }
}
