package com.acttub.actingapi.account.auth.adapter.db;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AppleTransferRecords;
import com.acttub.actingapi.platform.persistence.UniqueViolation;
import com.acttub.actingapi.platform.schema.IdentityProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 애플 팀 이전(SOMA-1245)의 신원 표 읽기·쓰기. 행 하나가 트랜잭션 하나다 — 애플 호출은 그 밖에서 한다(CONTRACT §5-4).
 */
@Repository
class PostgresAppleTransferRecords implements AppleTransferRecords {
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

    @Override
    public long countWithoutTransferSub() {
        return identities.countWithoutTransferSub(IdentityProvider.APPLE);
    }

    @Override
    public List<Target> withoutTransferSub(UUID after, int limit) {
        return targets(identities.withoutTransferSub(IdentityProvider.APPLE, cursor(after), Limit.of(limit)));
    }

    @Override
    public Outcome storeTransferSub(UUID identityId, String sub, String transferSub) {
        try {
            Integer stored = transaction.execute(status ->
                    identities.storeTransferSub(identityId, IdentityProvider.APPLE, sub, transferSub));
            return stored != null && stored == 1 ? Outcome.APPLIED : Outcome.SKIPPED;
        } catch (DataIntegrityViolationException race) {
            // 같은 이전용 ID 가 다른 신원에 있다. 다른 제약이면 그대로 던진다.
            if (UniqueViolation.of(race, TRANSFER_SUB_UNIQUE)) {
                return Outcome.CONFLICT;
            }
            throw race;
        }
    }

    @Override
    public long countAwaitingNewSub() {
        return identities.countAwaitingNewSub(IdentityProvider.APPLE);
    }

    @Override
    public List<Target> awaitingNewSub(UUID after, int limit) {
        return targets(identities.awaitingNewSub(IdentityProvider.APPLE, cursor(after), Limit.of(limit)));
    }

    @Override
    public Outcome applyNewSub(UUID identityId, String transferSub, String newSub, Instant now) {
        try {
            return transaction.execute(status -> {
                if (identities.existsByProviderAndProviderUidAndIdNot(IdentityProvider.APPLE, newSub, identityId)) {
                    return Outcome.CONFLICT;
                }
                return identities.applyNewSub(IdentityProvider.APPLE, transferSub, newSub, now) == 1
                        ? Outcome.APPLIED
                        : Outcome.SKIPPED;
            });
        } catch (DataIntegrityViolationException race) {
            // 확인한 뒤 같은 sub 의 신원이 생겼다(그 사이 새로 가입한 로그인). 다른 제약이면 그대로 던진다.
            if (UniqueViolation.of(race, PROVIDER_UID_UNIQUE)) {
                return Outcome.CONFLICT;
            }
            throw race;
        }
    }

    private static UUID cursor(UUID after) {
        return after == null ? FIRST : after;
    }

    private static List<Target> targets(List<UserIdentityJpaRepository.TransferTarget> rows) {
        return rows.stream().map(row -> new Target(row.getIdentityId(), row.getPayload())).toList();
    }
}
