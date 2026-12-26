package com.acttub.actingapi.reading.reading.schema;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code acti_chat_messages}(V127) — 액티한테 질문하기의 메시지 하나 (SOMA-1423).
 *
 * <p>(user_id, request_id, role) 가 유일하다. 질문(actor)만 있고 답(acti)이 없으면 아직 답을 기다리는 중이다. {@code seq} 는 DB 가
 * 매기는 넣은 차례이고 기록의 순서다. {@code reply} 는 답의 구조(말풍선·보기·인용) JSON 글이고 질문은 비어 있다.
 */
@Entity
@Table(name = "acti_chat_messages")
public class ActiChatMessageEntity extends AppGeneratedUuidEntity {

    @Column(name = "seq", insertable = false, updatable = false)
    private Long seq;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    @Column(name = "role", nullable = false)
    private String role;

    @Column(name = "body", nullable = false)
    private String body;

    @Column(name = "reply")
    private String reply;

    @Column(name = "script_id")
    private UUID scriptId;

    @Column(name = "reply_to_line_id")
    private UUID replyToLineId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ActiChatMessageEntity() {
    }

    public ActiChatMessageEntity(UUID id, UUID userId, UUID requestId, String role, String body, Instant createdAt) {
        super(id);
        this.userId = userId;
        this.requestId = requestId;
        this.role = role;
        this.body = body;
        this.createdAt = createdAt;
    }

    public long getSeq() {
        return seq;
    }

    public UUID getRequestId() {
        return requestId;
    }

    public String getRole() {
        return role;
    }

    public String getBody() {
        return body;
    }

    public String getReply() {
        return reply;
    }

    public UUID getScriptId() {
        return scriptId;
    }

    public UUID getReplyToLineId() {
        return replyToLineId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
