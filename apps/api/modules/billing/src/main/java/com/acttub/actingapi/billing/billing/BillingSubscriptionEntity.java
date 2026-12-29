package com.acttub.actingapi.billing.billing;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code billing_subscriptions}(V64) — 회원 한 명의 Pro 구독({@code uq_billing_subscriptions_user}). 상태·결제 수단·요금제는 DB 값
 * 그대로 문자열이다. CHECK 가 없어 {@code BillingRules} 와 저장소 문장이 값을 지킨다(apps/api/CONTRACT.md §5-3 ①).
 */
@Entity
@Table(name = "billing_subscriptions")
class BillingSubscriptionEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID userId;

    @Column(nullable = false)
    public String status;

    @Column(nullable = false)
    public String provider;

    public String customerKey;

    public String billingKey;

    public String cardCompany;

    public String cardNumber;

    @Column(nullable = false)
    public int amount;

    public Instant currentPeriodStart;

    public Instant currentPeriodEnd;

    public Instant canceledAt;

    @Column(nullable = false)
    public int retryCount;

    public Instant nextRetryAt;

    private Instant leaseUntil;

    @Column(nullable = false)
    public String plan;

    private String storeProductId;

    private String storeTransactionId;

    private Instant storeReadAt;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;

    protected BillingSubscriptionEntity() {
    }

    public BillingSubscriptionEntity(UUID id, UUID userId, String status, String provider, int amount, String plan) {
        super(id);
        this.userId = userId;
        this.status = status;
        this.provider = provider;
        this.amount = amount;
        this.plan = plan;
    }

}
