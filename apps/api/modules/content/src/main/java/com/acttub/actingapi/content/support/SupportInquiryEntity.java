package com.acttub.actingapi.content.support;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code support_inquiries}(V63·V81) — 로그인 없이 받는 웹 문의와 앱 안 의견.
 *
 * <p>{@code category}·{@code status} 는 DB 값이자 API 값이라 문자열 그대로 둔다. 허용 값은 DB 의 CHECK 가 지킨다.
 * {@code user_id} 는 유효한 액세스 토큰이 붙어 왔을 때만 있고 FK 가 없다.
 */
@Entity
@Table(name = "support_inquiries")
class SupportInquiryEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false, updatable = false)
    public String category;

    @Column(nullable = false, updatable = false)
    public String email;

    @Column(nullable = false, updatable = false)
    public String body;

    @Column(updatable = false)
    public UUID userId;

    @Column(updatable = false)
    public String client;

    @Column(nullable = false)
    public String status;

    @Column(nullable = false, updatable = false)
    public Instant createdAt;

    protected SupportInquiryEntity() {
    }

    public SupportInquiryEntity(UUID id, String category, String email, String body, UUID userId, String client,
            String status, Instant createdAt) {
        super(id);
        this.category = category;
        this.email = email;
        this.body = body;
        this.userId = userId;
        this.client = client;
        this.status = status;
        this.createdAt = createdAt;
    }

}
