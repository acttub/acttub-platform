package com.acttub.actingapi.billing.billing.adapter.db;

import java.util.UUID;

import com.acttub.actingapi.billing.billing.schema.BillingStoreReadEntity;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code billing_store_reads} 를 고치는 문장. 순번 매기기는 활성 계정을 함께 보는 upsert 라 {@link PostgresBillingRepository} 의 native 다. */
interface BillingStoreReadJpaRepository extends Repository<BillingStoreReadEntity, UUID> {

    /** 순번 {@code ticket} 보다 늦은 순번이 아직 반영되지 않았으면 반영한 순번을 {@code ticket} 으로 올린다. 1 이면 이번 결과를 쓸 차례다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BillingStoreReadEntity r set r.applied = :ticket
            where r.userId = :userId and r.applied < :ticket and :ticket <= r.issued
            """)
    int settle(UUID userId, long ticket);
}
