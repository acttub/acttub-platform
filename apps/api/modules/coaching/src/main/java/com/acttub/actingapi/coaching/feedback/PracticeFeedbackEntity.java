package com.acttub.actingapi.coaching.feedback;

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
class PracticeFeedbackEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    private UUID userId;

    private UUID practiceId;

    @Column(nullable = false)
    private String screen;

    @Column(nullable = false)
    private String trigger;

    private String body;

    private String contactEmail;

    private String contactPhone;

    private UUID requestId;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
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
