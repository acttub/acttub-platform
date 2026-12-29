package com.acttub.actingapi.community.community.schema;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.ContentStatus;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "community_comments")
public class CommunityCommentEntity extends AppGeneratedUuidEntity {

    @Column(name = "post_id", nullable = false)
    UUID postId;

    @Column(name = "author_id", nullable = false)
    UUID authorId;

    @Column(name = "body", nullable = false)
    String body;

    @Column(name = "anonymous", nullable = false)
    boolean anonymous;

    @Column(name = "parent_comment_id")
    UUID parentCommentId;

    @Convert(converter = ContentStatus.JpaConverter.class)
    @Column(name = "status", nullable = false, columnDefinition = "text")
    ContentStatus status;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    @Column(name = "updated_at", nullable = false, insertable = false, updatable = false)
    Instant updatedAt;

    @Column(name = "request_id")
    UUID requestId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "request_fingerprint", columnDefinition = "char(64)")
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
