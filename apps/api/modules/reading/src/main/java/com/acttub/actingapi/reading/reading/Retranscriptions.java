package com.acttub.actingapi.reading.reading;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 다시 받아쓸 녹음을 선점하고 임대가 유효할 때만 결과를 반영한다.
 *
 * <p>집기는 잠가 읽기({@code for update … skip locked})와 임대 적기 두 문장이다(apps/api/CONTRACT.md §5-9). 녹음의 주인이
 * 활성인지 보는 두 문장(집은 뒤의 녹음 읽기, 전사 채우기)은 auth 의 {@code users} 를 한 문장 안에서 읽어 native SQL 로 둔다.
 */
@Service
class Retranscriptions {
    record Claimed(UUID recordingId, String objectKey, Integer durationMs, int attempt, boolean current) {
    }

    private final ReadingRecordingRetranscriptJpaRepository queue;
    private final ReadingRecordingJpaRepository recordings;
    private final ReadingVoiceUsageJpaRepository usage;
    private final TransactionTemplate transaction;

    Retranscriptions(ReadingRecordingRetranscriptJpaRepository queue,
            ReadingRecordingJpaRepository recordings, ReadingVoiceUsageJpaRepository usage,
            PlatformTransactionManager transactionManager) {
        this.queue = queue;
        this.recordings = recordings;
        this.usage = usage;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    void enqueue(UUID recordingId, String objectKey, Instant now) {
        transaction.executeWithoutResult(status -> queue.enqueue(recordingId, objectKey, now));
    }

    Claimed claimNext(UUID leaseToken, Duration lease, int maxAttempts, LocalDate today, int userDailyLimit, Instant now) {
        return transaction.execute(status -> {
            queue.closeExhausted(now, maxAttempts);
            List<ReadingRecordingRetranscriptJpaRepository.Claimable> next = queue.lockNext(now, maxAttempts, today,
                    userDailyLimit, Limit.of(1));
            if (next.isEmpty()) {
                return null;
            }
            UUID recordingId = next.getFirst().recordingId();
            String objectKey = next.getFirst().objectKey();
            int attempt = next.getFirst().attemptCount() + 1;
            queue.lease(recordingId, leaseToken, now.plus(lease), now);
            // 탈퇴한 계정의 보관 녹음은 모델에 보내지 않는다(common.md 「모델을 기다린 뒤의 저장」) — 지금 녹음이 아닌 것으로 닫는다.
            var row = recordings.transcriptionTarget(recordingId, objectKey);
            return new Claimed(recordingId, objectKey, row == null ? null : row.durationMs(), attempt,
                    row != null && Boolean.TRUE.equals(row.current()));
        });
    }

    @Transactional(readOnly = true)
    public long transcribedOn(LocalDate day) {
        return usage.retranscriptionsOn(day);
    }

    void markTranscribing(UUID recordingId, UUID leaseToken, LocalDate today, Instant now) {
        transaction.executeWithoutResult(status -> {
            if (queue.markTranscribing(recordingId, leaseToken, now) == 1) {
                usage.addRetranscription(recordingId, today);
            }
        });
    }

    boolean fill(UUID recordingId, UUID leaseToken, String objectKey, String transcript, Double peakDb, Instant now) {
        return transaction.execute(status -> {
            List<String> line = recordings.myLineText(recordingId);
            Boolean matched = line.isEmpty() ? null : RecordingRules.matched(transcript, line.getFirst());
            // 받아쓰는 사이에 탈퇴했으면 채우지 않는다(stale).
            int updated = recordings.fill(recordingId, objectKey, transcript, matched, now);
            int leased = queue.close(recordingId, leaseToken, updated == 1 ? "done" : "stale", transcript, peakDb, now);
            if (leased == 0) {
                // 임대를 잃었다 — 녹음을 고친 것까지 되돌린다. 잠그는 순서(녹음 → 큐)는 녹음 삭제의 CASCADE 와 같게 둔다.
                status.setRollbackOnly();
                return false;
            }
            return updated == 1;
        });
    }

    void finish(UUID recordingId, UUID leaseToken, String status, Double peakDb, Instant now) {
        transaction.executeWithoutResult(tx -> queue.finish(recordingId, leaseToken, status, peakDb, now));
    }

    void fail(UUID recordingId, UUID leaseToken, String failure, boolean retry, Instant now) {
        transaction.executeWithoutResult(tx -> queue.fail(recordingId, leaseToken, retry ? "queued" : "failed", failure, now));
    }

    void release(UUID recordingId, UUID leaseToken, Instant now) {
        transaction.executeWithoutResult(tx -> queue.release(recordingId, leaseToken, now));
    }
}
