package com.acttub.actingapi.reading.reading;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntSupplier;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.reading.reading.ScriptCocreationJpaRepository.Row;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 생성은 요청 id로, 수정은 버전과 선점 시각으로 충돌을 가른다. 모델을 부르는 동안은 트랜잭션을 열지 않는다. */
@Service
class ScriptCocreations {
    enum Started {
        YES, IN_PROGRESS, OVER_LIMIT, OVER_FAILED_LIMIT, INACTIVE
    }

    private final ScriptCocreationJpaRepository rows;
    private final TransactionTemplate transaction;
    private final AccountRowLock accountRows;

    ScriptCocreations(ScriptCocreationJpaRepository rows,
            PlatformTransactionManager transactionManager,
            AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.rows = rows;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    Row find(UUID userId, UUID id) {
        return rows.find(id, userId);
    }

    Row pending(UUID userId, Instant since, Instant staleBefore) {
        return rows.pending(userId, since, staleBefore);
    }

    <T> T withSaveLock(UUID userId, UUID id, Function<Row, T> save) {
        return transaction.execute(tx -> {
            // Scripts/탈퇴와 같은 순서: 사용자 → 생성 행. create와 link도 이 트랜잭션에 참여한다.
            accountRows.lockRow(userId);
            return save.apply(rows.lock(id, userId));
        });
    }

    Row findByRequest(UUID userId, UUID requestId) {
        return rows.findByRequest(userId, requestId);
    }

    Started start(UUID id, UUID userId, UUID requestId, Instant now, Instant since, int limit, int failedLimit) {
        return transaction.execute(tx -> {
            if (!accountRows.lockActive(userId)) {
                return Started.INACTIVE;
            }
            if (rows.countSince(userId, since) >= limit) {
                return Started.OVER_LIMIT;
            }
            if (rows.failedSince(userId, since) >= failedLimit) {
                return Started.OVER_FAILED_LIMIT;
            }
            return rows.insertPending(id, userId, requestId, now) == 1 ? Started.YES : Started.IN_PROGRESS;
        });
    }

    void fail(UUID id) {
        update(() -> rows.fail(id));
    }

    void addFailed(UUID userId, Instant now) {
        update(() -> rows.addFailed(UUID.randomUUID(), userId, now));
    }

    int failedSince(UUID userId, Instant since) {
        return (int) rows.failedSince(userId, since);
    }

    void complete(UUID id, String conditions, String versions, String model, Instant now) {
        refuseIf(update(() -> rows.complete(id, conditions, versions, model, now)) != 1,
                409, "sample_script_in_progress");
    }

    int countSince(UUID userId, Instant since) {
        return (int) rows.countSince(userId, since);
    }

    List<String> recentConditions(UUID userId, int limit) {
        return rows.recentConditions(userId, Limit.of(limit));
    }

    boolean claim(UUID userId, UUID id, int version, int revisionLimit, Instant now, Instant staleBefore) {
        return update(() -> rows.claim(userId, id, version, revisionLimit, now, staleBefore)) == 1;
    }

    void release(UUID id, Instant since) {
        update(() -> rows.release(id, since));
    }

    void appendVersion(UUID id, Instant since, String versions, int currentVersion, Instant now) {
        refuseIf(update(() -> rows.appendVersion(id, since, versions, currentVersion, now)) != 1,
                409, "sample_script_version_conflict");
    }

    boolean restore(UUID userId, UUID id, int version, Instant now) {
        return update(() -> rows.restore(userId, id, version, now)) == 1;
    }

    void linkScript(UUID userId, UUID id, UUID scriptId, Instant now) {
        update(() -> rows.linkScript(userId, id, scriptId, now));
    }

    private int update(IntSupplier statement) {
        return transaction.execute(tx -> statement.getAsInt());
    }
}
