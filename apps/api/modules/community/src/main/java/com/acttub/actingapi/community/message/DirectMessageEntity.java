package com.acttub.actingapi.community.message;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** 대화 안의 메시지 한 줄(V108). 글자만이고 {@code (sender_user_id, request_id)} 가 재전송의 열쇠다. */
@Entity
@Table(name = "direct_messages")
class DirectMessageEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID conversationId;

    @Column(nullable = false)
    public UUID senderUserId;

    @Column(nullable = false)
    public String body;

    @Column(nullable = false)
    UUID requestId;

    @Column(nullable = false)
    public String requestFingerprint;

    @Column(nullable = false)
    public Instant createdAt;

    protected DirectMessageEntity() {
    }

    public DirectMessageEntity(UUID id, UUID conversationId, UUID senderUserId, String body, UUID requestId,
            String requestFingerprint, Instant createdAt) {
        super(id);
        this.conversationId = conversationId;
        this.senderUserId = senderUserId;
        this.body = body;
        this.requestId = requestId;
        this.requestFingerprint = requestFingerprint;
        this.createdAt = createdAt;
    }

}
