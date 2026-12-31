package com.acttub.actingapi.account.auth;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.UserIdentityJpaRepository.Target;
import com.acttub.actingapi.platform.persistence.UniqueViolation;
import com.acttub.actingapi.platform.schema.IdentityProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 애플 팀 이전(SOMA-1245)의 신원 표 읽기·쓰기. 행 하나가 트랜잭션 하나다 — 애플 호출은 그 밖에서 한다(CONTRACT §5-4).
 */
@Repository
class PostgresAppleTransferRecords {
    enum Outcome { APPLIED, SKIPPED, CONFLICT }

    /** Postgres 의 uuid 순서에서 가장 앞인 값. 커서가 없으면 여기서 시작한다. */
    private static final UUID FIRST = new UUID(0, 0);
    static final String TRANSFER_SUB_UNIQUE = "uq_user_identities_apple_transfer_sub";
    static final String PROVIDER_UID_UNIQUE = "uq_user_identities_provider_uid";

    private final UserIdentityJpaRepository identities;
    private final TransactionTemplate transaction;

    PostgresAppleTransferRecords(UserIdentityJpaRepository identities, PlatformTransactionManager transactionManager) {
        this.identities = identities;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    long countWithoutTransferSub() {
        return identities.countWithoutTransferSub(IdentityProvider.APPLE);
    }

    List<Target> withoutTransferSub(UUID after, int limit) {
        return List.copyOf(identities.withoutTransferSub(IdentityProvider.APPLE, cursor(after), Limit.of(limit)));
    }

    Outcome storeTransferSub(UUID identityId, String sub, String transferSub) {
        return update(TRANSFER_SUB_UNIQUE, status ->
                identities.storeTransferSub(identityId, IdentityProvider.APPLE, sub, transferSub) == 1
                        ? Outcome.APPLIED : Outcome.SKIPPED);
    }

    long countAwaitingNewSub() {
        return identities.countAwaitingNewSub(IdentityProvider.APPLE);
    }

    List<Target> awaitingNewSub(UUID after, int limit) {
        return List.copyOf(identities.awaitingNewSub(IdentityProvider.APPLE, cursor(after), Limit.of(limit)));
    }

    Outcome applyNewSub(UUID identityId, String transferSub, String newSub, Instant now) {
        return update(PROVIDER_UID_UNIQUE, status -> {
            if (identities.existsByProviderAndProviderUidAndIdNot(IdentityProvider.APPLE, newSub, identityId)) {
                return Outcome.CONFLICT;
            }
            return identities.applyNewSub(IdentityProvider.APPLE, transferSub, newSub, now) == 1
                    ? Outcome.APPLIED : Outcome.SKIPPED;
        });
    }

    /** 같은 ID를 다른 신원이 먼저 받은 경우만 충돌로 센다. 다른 제약 위반은 그대로 던진다. */
    private Outcome update(String constraint, TransactionCallback<Outcome> change) {
        try {
            return transaction.execute(change);
        } catch (DataIntegrityViolationException race) {
            if (UniqueViolation.of(race, constraint)) {
                return Outcome.CONFLICT;
            }
            throw race;
        }
    }

    private static UUID cursor(UUID after) {
        return after == null ? FIRST : after;
    }
}
