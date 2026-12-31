package com.acttub.actingapi.reading.reading;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.reading.reading.ScriptUploadJpaRepository.Removed;
import com.acttub.actingapi.reading.reading.ScriptUploadJpaRepository.Source;
import com.acttub.actingapi.reading.reading.ScriptUploadJpaRepository.Upload;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 원본 파일의 자리를 먼저 확보하고, 연결되지 않은 파일을 지울 때 같은 트랜잭션에서 객체 삭제를 예약한다. */
@Service
class ScriptUploads {
    enum Reserved { YES, OVER_LIMIT, INACTIVE }

    private final ScriptUploadJpaRepository rows;
    private final TransactionTemplate transaction;
    private final ScriptFileCleanup cleanup;
    private final AccountRowLock accountRows;

    ScriptUploads(ScriptUploadJpaRepository rows, PlatformTransactionManager manager,
            ScriptFileCleanup cleanup, AccountRowLock accountRows) {
        this.rows = rows;
        this.transaction = new TransactionTemplate(manager);
        this.cleanup = cleanup;
        this.accountRows = accountRows;
    }

    Reserved reserve(UUID userId, UUID uploadId, String objectKey, String fileName, long byteSize, Instant expiresAt, Instant now) {
        return transaction.execute(status -> {
            if (!accountRows.lockActive(userId)) {
                return Reserved.INACTIVE;
            }
            if (rows.countSince(userId, now.minus(Duration.ofDays(1))) >= ScriptFileRules.DAILY_UPLOADS) {
                return Reserved.OVER_LIMIT;
            }
            rows.insert(uploadId, userId, objectKey, fileName, byteSize, expiresAt, now);
            return Reserved.YES;
        });
    }

    Upload find(UUID userId, UUID uploadId) {
        return rows.find(uploadId, userId);
    }

    void saveText(UUID uploadId, String rawText, Instant now) {
        transaction.executeWithoutResult(status -> rows.saveText(uploadId, rawText, now));
    }

    void recordFailure(UUID uploadId, String failure, Instant keptUntil, Instant now) {
        transaction.executeWithoutResult(status -> rows.recordFailure(uploadId, failure, ScriptFileRules.FAILED_KEPT, keptUntil, now));
    }

    List<UUID> sweepUnlinked(Instant before, Instant now) {
        return transaction.execute(status -> {
            Map<UUID, List<Removed>> byUser = new LinkedHashMap<>();
            for (Removed file : rows.sweepUnlinked(before, now)) {
                byUser.computeIfAbsent(file.userId(), user -> new ArrayList<>()).add(file);
            }
            List<UUID> scheduled = new ArrayList<>();
            byUser.forEach((userId, files) -> scheduled.add(cleanup.schedule(userId,
                    files.stream().map(Removed::objectKey).toList(), now,
                    files.stream().map(Removed::expiresAt).max(Instant::compareTo).orElseThrow())));
            return scheduled;
        });
    }

    /** 탈퇴와 대본 삭제가 연 트랜잭션 안에서 원본을 지우고 주소 시한 뒤의 객체 삭제를 예약한다. */
    List<UUID> removeOfUser(UUID userId, Instant now) {
        return schedule(userId, rows.removeOfUser(userId), now);
    }

    List<UUID> removeOfScript(UUID userId, UUID scriptId, Instant now) {
        return schedule(userId, rows.removeOfScript(scriptId), now);
    }

    private List<UUID> schedule(UUID userId, List<Source> files, Instant now) {
        if (files.isEmpty()) return List.of();
        return List.of(cleanup.schedule(userId, files.stream().map(Source::objectKey).toList(), now,
                files.stream().map(Source::expiresAt).max(Instant::compareTo).orElseThrow()));
    }
}
