package com.acttub.actingapi.community.message;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * 두 사람 사이의 1:1 대화 한 줄(V108). 먼저 보낸 쪽이 {@code starter} 다. 읽은 시각과 푸시 시각은 참여자마다 칸이 따로 있다.
 */
@Entity
@Table(name = "direct_conversations")
class DirectConversationEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID starterUserId;

    @Column(nullable = false)
    public UUID recipientUserId;

    public UUID originPostId;

    public Instant starterReadAt;

    public Instant recipientReadAt;

    Instant starterPushedAt;

    Instant recipientPushedAt;

    public Instant lastMessageAt;

    @Column(nullable = false)
    public Instant createdAt;

    protected DirectConversationEntity() {
    }

    public DirectConversationEntity(UUID id, UUID starterUserId, UUID recipientUserId, UUID originPostId, Instant createdAt) {
        super(id);
        this.starterUserId = starterUserId;
        this.recipientUserId = recipientUserId;
        this.originPostId = originPostId;
        this.createdAt = createdAt;
    }

}
