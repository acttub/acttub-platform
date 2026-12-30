package com.acttub.actingapi.account.consent;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.ConsentAction;
import com.acttub.actingapi.platform.schema.ConsentType;
import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 계정의 엔티티를 공개하지 않고 공통 매핑 시험에서 실제 저장 경로를 거친다. */
public final class ConsentFixtures {
    private ConsentFixtures() { }

    public static void saveConsent(EntityManager entityManager, UUID userId) {
        UUID documentId = UUID.randomUUID();
        new SimpleJpaRepository<ConsentDocumentEntity, UUID>(ConsentDocumentEntity.class, entityManager)
                .save(new ConsentDocumentEntity(documentId, ConsentType.TERMS, "v-" + userId, "t", "b", true));
        new SimpleJpaRepository<UserConsentEntity, UUID>(UserConsentEntity.class, entityManager)
                .save(new UserConsentEntity(UUID.randomUUID(), userId, documentId, ConsentAction.GRANTED, Instant.now()));
    }
}
