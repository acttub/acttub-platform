package com.acttub.actingapi.billing.billing.schema;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code billing_store_reads}(V127) — 사람마다 RevenueCat 조회에 매긴 순번(issued)과 결과를 반영한 가장 늦은 순번(applied). 늦게
 * 도착한 옛 응답이 새 구독 상태를 되돌리지 않게 한다.
 *
 * <p>순번 매기기는 활성 계정만 넣는 native {@code INSERT … SELECT … ON CONFLICT DO UPDATE … RETURNING}(CONTRACT §5-2)이고, 반영
 * 적기는 HQL 조건부 UPDATE 다.
 */
@Entity
@Table(name = "billing_store_reads")
public class BillingStoreReadEntity {

    @Id
    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "issued", nullable = false)
    private long issued;

    @Column(name = "applied", nullable = false)
    private long applied;

    protected BillingStoreReadEntity() {
    }
}
