package com.acttub.actingapi.account.consent;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AcceptedConsent;
import com.acttub.actingapi.account.auth.SignupConsents;
import com.acttub.actingapi.platform.schema.ConsentAction;
import com.acttub.actingapi.platform.schema.ConsentType;
import jakarta.persistence.Tuple;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;

interface UserConsentJpaRepository extends JpaRepository<UserConsentEntity, UUID>, SignupConsents {

    /** 보호 요청마다 문서별 마지막 결정 한 줄만 색인으로 찾는다. 종류와 필수 여부도 같은 문장에서 읽는다. */
    @NativeQuery("""
            SELECT c.id,c.user_id,c.document_id,c.action,c.occurred_at,
                   d.type AS document_type,d.required AS document_required
            FROM consent_documents d
            CROSS JOIN LATERAL (
                SELECT id,user_id,document_id,action,occurred_at
                FROM user_consents
                WHERE user_id=:userId AND document_id=d.id
                ORDER BY occurred_at DESC,id DESC
                LIMIT 1) c
            ORDER BY c.document_id
            """)
    List<Tuple> lastDecisions(UUID userId);

    default List<CurrentConsent> currentConsentsOf(UUID userId) {
        return lastDecisions(userId).stream()
                .map(row -> new CurrentConsent(
                        consent(row),
                        ConsentType.valueOf(row.get("document_type", String.class).toUpperCase(Locale.ROOT)).dbValue(),
                        row.get("document_required", Boolean.class)))
                .toList();
    }

    /**
     * 돌려주는 값은 <b>저장된 값</b>이다. {@code timestamptz} 는 마이크로초까지만 담으므로 시계가 준
     * 나노초를 그대로 돌려주면, 같은 결정을 다시 보낸 응답(저장된 행을 읽은 것)과 1µs 가 갈릴 수 있다 —
     * 응답을 6자리로 자를 때 첫 값은 반올림되고 저장된 값은 내림되기 때문이다. 저장 전에 같은
     * 정밀도로 잘라 둘을 같게 한다.
     */
    default ConsentEvent record(UUID userId, UUID documentId, String action, Instant occurredAt) {
        UUID id = UUID.randomUUID();
        Instant stored = occurredAt.truncatedTo(ChronoUnit.MICROS);
        save(new UserConsentEntity(
                id,
                userId,
                documentId,
                parseAction(action),
                stored));
        return new ConsentEvent(id, userId, documentId, action, stored);
    }

    /** 가입 트랜잭션에 참여한다. 결정마다 한 문장이고 받은 순서대로 넣는다. */
    @Override
    default void record(UUID userId, List<AcceptedConsent> consents, Instant now) {
        for (AcceptedConsent consent : consents) {
            insert(UUID.randomUUID(), userId, consent.documentId(), parseAction(consent.action()), now);
        }
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into UserConsentEntity (id, userId, documentId, action, occurredAt)
            values (:id, :userId, :documentId, :action, :occurredAt)
            """)
    void insert(UUID id, UUID userId, UUID documentId, ConsentAction action, Instant occurredAt);

    private static ConsentAction parseAction(String raw) {
        return ConsentAction.valueOf(raw.toUpperCase(Locale.ROOT));
    }

    private static ConsentEvent consent(Tuple row) {
        return new ConsentEvent(
                row.get("id", UUID.class),
                row.get("user_id", UUID.class),
                row.get("document_id", UUID.class),
                parseAction(row.get("action", String.class)).dbValue(),
                row.get("occurred_at", Instant.class));
    }
}
