package com.acttub.actingapi.account.portfolio;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.PortfolioCreditKind;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** {@code portfolio_credits} — 포트폴리오의 경력 하나. {@code sort_order} 가 보이는 순서다. */
@Entity
@Table(name = "portfolio_credits")
class PortfolioCreditEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID userId;

    @Column(nullable = false)
    public String title;

    @Column(nullable = false)
    public String role;

    @Column(nullable = false)
    public int year;

    @Convert(converter = PortfolioCreditKind.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public PortfolioCreditKind kind;

    @Column(nullable = false)
    public int sortOrder;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant updatedAt;

    protected PortfolioCreditEntity() {
    }

    public PortfolioCreditEntity(
            UUID id,
            UUID userId,
            String title,
            String role,
            int year,
            PortfolioCreditKind kind,
            int sortOrder) {
        super(id);
        this.userId = userId;
        this.title = title;
        this.role = role;
        this.year = year;
        this.kind = kind;
        this.sortOrder = sortOrder;
    }

}
