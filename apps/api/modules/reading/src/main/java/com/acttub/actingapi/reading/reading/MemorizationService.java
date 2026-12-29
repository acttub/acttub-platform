package com.acttub.actingapi.reading.reading;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.platform.schema.MemorizationStatus;
import com.acttub.actingapi.platform.schema.ScriptLineKind;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 암기는 대사 줄에만 남긴다. 이관과 겹쳐도 주인이 바뀐 대본에 표시가 남지 않도록 계정과 대본을 차례로 잠근다.
 * 같은 상태면 갱신 시각을 유지하고, 경합해도 마지막 요청이 남도록 한 문장에서 넣거나 고친다(CONTRACT §5-2).
 */
@Service
class MemorizationService {
    record Change(Outcome outcome, MemorizationView view) {
    }

    enum Outcome {
        SAVED,
        UNCHANGED,
        /** 지문·장면 줄 — 대사 줄만 표시할 수 있다. */
        INVALID_LINE
    }

    record MemorizationView(UUID lineId, String status, Instant updatedAt) {
    }

    private final Clock clock;
    private final ScriptJpaRepository scripts;
    private final LineMemorizationJpaRepository memorization;
    private final TransactionTemplate transaction;
    private final AccountRowLock accountRows;

    MemorizationService(
            Clock clock, ScriptJpaRepository scripts,
            LineMemorizationJpaRepository memorization,
            PlatformTransactionManager transactionManager,
            AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.clock = clock;
        this.scripts = scripts;
        this.memorization = memorization;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** 마지막 요청이 남는다(두 기기가 다르게 갱신해도). 같은 상태의 재전송은 갱신 시각을 바꾸지 않는다. */
    MemorizationView set(UUID userId, UUID lineId, String status) {
        Change change = set(userId, lineId, status, clock.instant());
        refuseIf(change == null, 404, "line_not_found");
        refuseIf(change.outcome() == Outcome.INVALID_LINE, 422, "invalid_line");
        return change.view();
    }

    Change set(UUID userId, UUID lineId, String status, Instant now) {
        // timestamptz 는 마이크로초까지만 남으므로 같은 정밀도로 적고 비교한다.
        Instant stamp = now.truncatedTo(ChronoUnit.MICROS);
        return transaction.execute(tx -> {
            if (!accountRows.lockActive(userId)) {
                return null;
            }
            String kind = memorization.lockScript(userId, lineId);
            if (kind == null) return null;
            if (!ScriptLineKind.DIALOGUE.dbValue().equals(kind)) {
                return new Change(Outcome.INVALID_LINE, null);
            }
            memorization.upsert(UUID.randomUUID(), userId, lineId,
                    MemorizationStatus.valueOf(status.toUpperCase(Locale.ROOT)), stamp);
            MemorizationView view = view(memorization.find(userId, lineId).orElseThrow());
            return new Change(view.updatedAt().equals(stamp) ? Outcome.SAVED : Outcome.UNCHANGED, view);
        });
    }

    List<MemorizationView> list(UUID userId, UUID scriptId) {
        var rows = listIfOwned(userId, scriptId);
        refuseIf(rows == null, 404, "script_not_found");
        return rows;
    }

    List<MemorizationView> listIfOwned(UUID userId, UUID scriptId) {
        if (scripts.owned(scriptId, userId).isEmpty()) {
            return null;
        }
        return memorization.ofScript(userId, scriptId).stream().map(MemorizationService::view).toList();
    }

    private static MemorizationView view(LineMemorizationEntity row) {
        return new MemorizationView(row.lineId, row.status.dbValue(), row.updatedAt);
    }
}
