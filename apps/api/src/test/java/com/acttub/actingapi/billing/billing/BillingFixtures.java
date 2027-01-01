package com.acttub.actingapi.billing.billing;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 공통 매핑 시험에서 비공개 결제 엔티티를 외래 키 순서로 저장한다. */
public final class BillingFixtures {
    private BillingFixtures() { }

    public static void saveSubscriptionAndPayment(EntityManager entityManager, UUID userId) {
        UUID subscriptionId = UUID.randomUUID();
        new SimpleJpaRepository<BillingSubscriptionEntity, UUID>(BillingSubscriptionEntity.class, entityManager)
                .save(new BillingSubscriptionEntity(subscriptionId, userId, "expired", "toss", 3900, "monthly"));
        new SimpleJpaRepository<BillingCheckoutEntity, UUID>(BillingCheckoutEntity.class, entityManager)
                .save(new BillingCheckoutEntity(UUID.randomUUID(), userId, "state-" + userId, "subscribe",
                        "ck-" + userId, "order-" + userId, "open", Instant.now().plusSeconds(600), "monthly"));
        new SimpleJpaRepository<BillingProGrantEntity, UUID>(BillingProGrantEntity.class, entityManager)
                .save(new BillingProGrantEntity(UUID.randomUUID(), userId, Instant.now(), Instant.now().plusSeconds(60), "test"));
        entityManager.flush();
        new SimpleJpaRepository<BillingPaymentEntity, UUID>(BillingPaymentEntity.class, entityManager)
                .save(new BillingPaymentEntity(UUID.randomUUID(), subscriptionId, userId, "pay-" + userId, "first",
                        3900, "done", Instant.now(), Instant.now().plusSeconds(60), 1));
        entityManager.flush();
    }
}
