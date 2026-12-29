package com.acttub.actingapi.account.portfolio;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code portfolios} — 회원당 하나이고 처음 편집할 때 생긴다. PK 가 {@code user_id} 로
 * <b>FK 겸 PK</b> 다 (apps/api/CONTRACT.md §5-3-2).
 *
 * <p>공유 링크는 기본 꺼짐이다. {@code share_slug} 는 처음 켤 때 생기고 꺼도 남아, 다시 켜면
 * 같은 주소가 열린다 (ADR-030).
 */
@Entity
@Table(name = "portfolios")
class PortfolioEntity {

    @Id
    @Column(nullable = false)
    public UUID userId;

    public String intro;

    @Column(nullable = false)
    public boolean shareEnabled;

    public String shareSlug;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant updatedAt;

    protected PortfolioEntity() {
    }

    public PortfolioEntity(UUID userId, String intro) {
        this.userId = userId;
        this.intro = intro;
    }

}
