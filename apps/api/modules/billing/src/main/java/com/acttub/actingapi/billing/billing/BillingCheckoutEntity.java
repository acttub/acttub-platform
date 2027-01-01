package com.acttub.actingapi.billing.billing;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** {@code billing_checkouts}(V64) — 카드 등록 창 하나. {@code state_hash} 가 유일하고({@code uq_billing_checkouts_state}) 한 번만 집힌다. */
@Entity
@Table(name = "billing_checkouts")
class BillingCheckoutEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID userId;

    @Column(nullable = false)
    public String stateHash;

    @Column(nullable = false)
    public String purpose;

    @Column(nullable = false)
    public String customerKey;

    @Column(nullable = false)
    public String orderId;

    @Column(nullable = false)
    private String status;

    private String resultCode;

    @Column(nullable = false)
    public Instant expiresAt;

    @Column(nullable = false)
    public String plan;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;

    protected BillingCheckoutEntity() {
    }

    public BillingCheckoutEntity(UUID id, UUID userId, String stateHash, String purpose, String customerKey, String orderId,
            String status, Instant expiresAt, String plan) {
        super(id);
        this.userId = userId;
        this.stateHash = stateHash;
        this.purpose = purpose;
        this.customerKey = customerKey;
        this.orderId = orderId;
        this.status = status;
        this.expiresAt = expiresAt;
        this.plan = plan;
    }

}
