package com.acttub.actingapi.community.community;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.ContentStatus;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "community_posts")
class CommunityPostEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    UUID categoryId;

    @Column(nullable = false)
    UUID authorId;

    @Column(nullable = false)
    String title;

    @Column(nullable = false)
    String body;

    @Column(nullable = false)
    boolean anonymous;

    UUID challengeId;

    @Convert(converter = ContentStatus.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    ContentStatus status;

    @Column(nullable = false)
    int likeCount;

    @Column(nullable = false)
    int commentCount;

    @Column(nullable = false)
    int viewCount;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant updatedAt;

    UUID requestId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(columnDefinition = "char(64)")
    String requestFingerprint;

    protected CommunityPostEntity() {
    }

    /** @param requestId 앱이 만든 요청 id. 보내지 않은 쓰기면 지문과 함께 {@code null} */
    public CommunityPostEntity(UUID id, UUID categoryId, UUID authorId, String title, String body,
            boolean anonymous, UUID challengeId, ContentStatus status, UUID requestId, String requestFingerprint) {
        super(id);
        this.challengeId = challengeId;
        this.categoryId = categoryId;
        this.authorId = authorId;
        this.title = title;
        this.body = body;
        this.anonymous = anonymous;
        this.status = status;
        this.requestId = requestId;
        this.requestFingerprint = requestFingerprint;
    }
}
