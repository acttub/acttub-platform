package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code reading_session_ratings}(V40) — 회차 하나에 사람 하나가 남기는 평가 (reading.session).
 *
 * <p>(session_id, user_id) 가 유일하고 다시 남기면 같은 행을 덮어쓴다. {@code rating} 은 DB 값이자 API 값이라 문자열 그대로
 * 둔다(허용 값은 DB 의 CHECK 가 지킨다). {@code request_id} 는 마지막으로 반영한 요청이다.
 */
@Entity
@Table(name = "reading_session_ratings")
class ReadingSessionRatingEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    private UUID sessionId;

    @Column(nullable = false)
    private UUID userId;

    @Column(nullable = false)
    public String rating;

    public String comment;

    @Column(nullable = false)
    public UUID requestId;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    public Instant updatedAt;

    protected ReadingSessionRatingEntity() {
    }

    ReadingSessionRatingEntity(
            UUID id, UUID sessionId, UUID userId, String rating, String comment, UUID requestId, Instant createdAt,
            Instant updatedAt) {
        super(id);
        this.sessionId = sessionId;
        this.userId = userId;
        this.rating = rating;
        this.comment = comment;
        this.requestId = requestId;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

}
