package com.acttub.actingapi.account.transfer;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 계정의 엔티티를 공개하지 않고 공통 매핑 시험에서 실제 저장 경로를 거친다. */
public final class TransferFixtures {
    private TransferFixtures() { }

    public static void saveCode(EntityManager entityManager, UUID userId) {
        new SimpleJpaRepository<GuestTransferCodeEntity, UUID>(GuestTransferCodeEntity.class, entityManager)
                .save(new GuestTransferCodeEntity(UUID.randomUUID(), userId, "c".repeat(64),
                        Instant.now().plusSeconds(600)));
    }
}
