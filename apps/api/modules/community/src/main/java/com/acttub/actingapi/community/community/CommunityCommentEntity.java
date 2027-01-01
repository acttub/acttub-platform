package com.acttub.actingapi.community.community;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.ContentStatus;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "community_comments")
class CommunityCommentEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    UUID postId;

    @Column(nullable = false)
    UUID authorId;

    @Column(nullable = false)
    String body;

    @Column(nullable = false)
    boolean anonymous;

    UUID parentCommentId;

    @Convert(converter = ContentStatus.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    ContentStatus status;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant updatedAt;

    UUID requestId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(columnDefinition = "char(64)")
    String requestFingerprint;

    protected CommunityCommentEntity() {
    }

    /** @param requestId 앱이 만든 요청 id. 보내지 않은 쓰기면 지문과 함께 {@code null} */
    public CommunityCommentEntity(UUID id, UUID postId, UUID authorId, String body,
            boolean anonymous, UUID parentCommentId, ContentStatus status, UUID requestId, String requestFingerprint) {
        super(id);
        this.parentCommentId = parentCommentId;
        this.postId = postId;
        this.authorId = authorId;
        this.body = body;
        this.anonymous = anonymous;
        this.status = status;
        this.requestId = requestId;
        this.requestFingerprint = requestFingerprint;
    }
}
