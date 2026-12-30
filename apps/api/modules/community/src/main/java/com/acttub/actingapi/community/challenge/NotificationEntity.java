package com.acttub.actingapi.community.challenge;
import java.time.Instant;
import java.util.UUID;
import com.acttub.actingapi.platform.schema.*;
import jakarta.persistence.*;

@Entity
@Table(name="notifications")
class NotificationEntity extends AppGeneratedUuidEntity {
    @Column(nullable = false)
    public UUID userId;
    @Convert(converter=NotificationKind.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public NotificationKind kind;
    @Column(nullable = true)
    public UUID actorUserId;
    @Column(nullable = true)
    public UUID challengeId;
    @Column(nullable = true)
    public UUID postId;
    @Column(nullable = true)
    public UUID communityCommentId;
    @Column(nullable = true)
    public UUID entryId;
    @Column(nullable = true)
    public UUID commentId;
    @Column(nullable = false)
    public String eventKey;
    @Column(nullable = false)
    public String groupKey;
    @Column(nullable = false)
    public Instant createdAt;
    @Column(nullable = true)
    public Instant readAt;
    @Column(nullable = false)
    public Instant expiresAt;
    @Column(nullable = true)
    public Instant pushAfter;
    @Convert(converter=NotificationPushStatus.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public NotificationPushStatus pushStatus;
    @Column(nullable = true)
    public Instant pushAttemptedAt;

    protected NotificationEntity() { }
}
