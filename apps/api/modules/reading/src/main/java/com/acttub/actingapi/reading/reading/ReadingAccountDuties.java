package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountErasure;
import com.acttub.actingapi.account.auth.AccountErasureStep;
import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.account.auth.ClosingAccount;
import com.acttub.actingapi.account.profile.RetainedRecordings;
import com.acttub.actingapi.account.transfer.ReadingOwnership;
import org.springframework.stereotype.Component;

/**
 * 리딩 자료의 이관, 탈퇴, 보관 기한 만료를 맡는다. 계정이 연 트랜잭션에 참여한다.
 * 보관에 동의한 녹음만 회차·줄과의 연결을 끊고 남긴 뒤 3년 뒤에 파기한다.
 */
@Component("postgresReadingAccountErasure")
class ReadingAccountDuties implements AccountErasure, RetainedRecordings, ReadingOwnership {
    private final ReadingAccountJpaRepository rows;
    private final AccountRowLock accounts;
    private final ScriptUploads uploads;
    private final ReadingRecordingCleanup recordings;

    ReadingAccountDuties(ReadingAccountJpaRepository rows, AccountRowLock accounts, ScriptUploads uploads,
            ReadingRecordingCleanup recordings) {
        this.rows = rows;
        this.accounts = accounts;
        this.uploads = uploads;
        this.recordings = recordings;
    }

    @Override
    public void reassign(UUID from, UUID to) {
        accounts.lockRow(from);
        rows.clearScriptConflicts(from, to);
        rows.clearSessionConflicts(from, to);
        rows.moveScripts(from, to);
        rows.moveSessions(from, to);
        rows.moveRecordings(from, to);
        rows.moveMemorization(from, to);
        rows.moveRatings(from, to);
        rows.moveUploads(from, to);
        rows.moveImports(from, to);
    }

    @Override
    public Set<AccountErasureStep> steps() {
        return EnumSet.of(AccountErasureStep.READING, AccountErasureStep.READING_VOICE_USAGE);
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        return switch (step) {
            case READING -> eraseReading(account.userId(), account.retainMedia(), account.now());
            case READING_VOICE_USAGE -> {
                rows.deleteVoiceUsage(account.userId());
                yield List.of();
            }
            default -> throw new IllegalArgumentException("not a reading step: " + step);
        };
    }

    @Override
    public List<UUID> purgeOf(UUID userId, Instant now) {
        List<String> objectKeys = rows.deleteRecordings(userId);
        return objectKeys.isEmpty() ? List.of() : List.of(recordings.schedule(userId, objectKeys, now));
    }

    /**
     * 먼저 이 사람의 대본·회차 행을 잡는다 — 리딩의 쓰기(회차 시작·암기 갱신은 대본 행, 진행 저장·녹음 저장은 회차 행)가 같은
     * 행을 잡으므로 겹쳐도 순서가 정해진다: 쓰기가 먼저면 그 행까지 여기서 지우고, 파기가 먼저면 쓰기는 없는 행을 보고 404 다.
     * 다시 온 탈퇴는 지울 것이 없어 아무것도 하지 않는다.
     */
    private List<UUID> eraseReading(UUID userId, boolean retainRecordings, Instant now) {
        rows.lockScripts(userId);
        rows.lockSessions(userId);
        List<UUID> cleanups = new ArrayList<>(uploads.removeOfUser(userId, now));
        if (retainRecordings) {
            rows.retainRecordings(userId, now);
        } else {
            cleanups.addAll(purgeOf(userId, now));
        }
        rows.deleteMemorization(userId);
        rows.deleteRatings(userId);
        rows.deleteSessions(userId);
        rows.deleteLines(userId);
        rows.deleteCharacters(userId);
        rows.deleteScripts(userId);
        rows.deleteImports(userId);
        rows.deleteCocreations(userId);
        return cleanups;
    }
}
