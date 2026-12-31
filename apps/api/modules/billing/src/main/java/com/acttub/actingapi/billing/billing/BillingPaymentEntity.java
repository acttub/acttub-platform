package com.acttub.actingapi.billing.billing;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** {@code billing_payments}(V64) — 결제 시도 하나. 주문 번호가 유일하고({@code uq_billing_payments_order}) 같은 주문은 한 번만 기록된다. */
@Entity
@Table(name = "billing_payments")
class BillingPaymentEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID subscriptionId;

    @Column(nullable = false)
    public UUID userId;

    @Column(nullable = false)
    public String orderId;

    @Column(nullable = false)
    public String kind;

    @Column(nullable = false)
    public int amount;

    @Column(nullable = false)
    public String status;

    @Column(nullable = false)
    public Instant periodStart;

    @Column(nullable = false)
    public Instant periodEnd;

    @Column(nullable = false)
    public int attempt;

    private String approvedAt;

    private String failureCode;

    @Column(nullable = false, insertable = false)
    private int checkCount;

    /** done 결제의 효과(V116, SOMA-1284): served(구독 기간이 됨)·pending(되지 못했고 환불 알림 전)·refund(환불 대상으로 알림). 그 밖의 결제와 옛 결제는 null. */
    public String effect;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;

    protected BillingPaymentEntity() {
    }

    public BillingPaymentEntity(UUID id, UUID subscriptionId, UUID userId, String orderId, String kind, int amount,
            String status, Instant periodStart, Instant periodEnd, int attempt) {
        super(id);
        this.subscriptionId = subscriptionId;
        this.userId = userId;
        this.orderId = orderId;
        this.kind = kind;
        this.amount = amount;
        this.status = status;
        this.periodStart = periodStart;
        this.periodEnd = periodEnd;
        this.attempt = attempt;
    }

}
