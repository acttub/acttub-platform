package com.acttub.actingapi.coaching.feedback.schema;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code practice_feedback}(V14) — 전에 받은 이탈 설문 한 건. 새 설문은 받지 않는다.
 *
 * <p>화면·계기 칸은 DB 값이자 API 값이라 문자열 그대로 둔다. 허용 값은 DB 의 CHECK 가 지키고, {@code FeedbackScreen}·
 * {@code FeedbackTrigger} 가 CHECK 와 같은지는 {@code ValueCheckCatalogIT} 가 본다. 시트에 보내던 칸({@code sheet_seq}·
 * {@code sheet_synced_at})은 쓰는 코드가 없어 매핑하지 않는다.
 */
@Entity
@Table(name = "practice_feedback")
public class PracticeFeedbackEntity extends AppGeneratedUuidEntity {

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "practice_id")
    private UUID practiceId;

    @Column(name = "screen", nullable = false)
    private String screen;

    @Column(name = "trigger", nullable = false)
    private String trigger;

    @Column(name = "body")
    private String body;

    @Column(name = "contact_email")
    private String contactEmail;

    @Column(name = "contact_phone")
    private String contactPhone;

    @Column(name = "request_id")
    private UUID requestId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PracticeFeedbackEntity() {
    }

    public PracticeFeedbackEntity(UUID id, UUID userId, String screen, String trigger, UUID requestId, Instant createdAt) {
        super(id);
        this.userId = userId;
        this.screen = screen;
        this.trigger = trigger;
        this.requestId = requestId;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }
}
