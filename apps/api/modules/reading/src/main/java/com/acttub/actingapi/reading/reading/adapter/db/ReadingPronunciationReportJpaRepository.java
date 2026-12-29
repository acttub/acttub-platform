package com.acttub.actingapi.reading.reading.adapter.db;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.schema.ReadingPronunciationReportEntity;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.Repository;

/**
 * {@code reading_pronunciation_reports} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). 완료·실패·임대는 조건부 UPDATE 한
 * 문장이고 영향 행 수가 임대를 쥐고 있었는지를 말한다.
 */
interface ReadingPronunciationReportJpaRepository extends Repository<ReadingPronunciationReportEntity, UUID> {

    /** 상태와 결과(jsonb 를 글로), 채점 진행. */
    interface State {
        String getStatus();

        String getResult();

        Integer getProgressDone();

        Integer getProgressTotal();
    }

    /** 집을 행. */
    interface Claimable {
        UUID getId();

        UUID getReadingSessionId();

        int getAttemptCount();

        int getReleaseCount();
    }

    @Query("""
            select r.status as status, r.result as result, r.progressDone as progressDone, r.progressTotal as progressTotal
            from ReadingPronunciationReportEntity r join ReadingSessionEntity s on s.id = r.readingSessionId
            where s.id = :sessionId and s.userId = :userId
            """)
    Optional<State> state(UUID sessionId, UUID userId);

    /** 보고서 주인과 처음 요청한 시각(SOMA-1169). */
    interface Owner {
        UUID getUserId();

        Instant getCreatedAt();
    }

    @Query("select r.userId as userId, r.createdAt as createdAt from ReadingPronunciationReportEntity r where r.id = :id")
    Optional<Owner> owner(UUID id);

    /** 회차마다 한 행이다. 이미 있으면 0행이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ReadingPronunciationReportEntity (id, readingSessionId, userId, status, createdAt, updatedAt)
            values (:id, :sessionId, :userId, 'queued', :now, :now)
            on conflict (readingSessionId) do nothing
            """)
    int enqueue(UUID id, UUID sessionId, UUID userId, Instant now);

    /** 임대가 끝났고 시도를 다 쓴 running 을 닫는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingPronunciationReportEntity r
            set r.status = 'failed', r.failure = 'lease_expired', r.leaseToken = null, r.leaseUntil = null, r.lineScores = null,
                r.updatedAt = :now
            where r.status = 'running' and r.leaseUntil < :now and r.attemptCount >= :maxAttempts
            """)
    int closeExhausted(Instant now, int maxAttempts);

    /**
     * 기다리는 것(또는 임대가 끝난 running)을 하나 잠가 읽는다. {@code since} 뒤에 채점을 시작했거나 끝낸 보고서가 적은 사람의 것이 먼저고,
     * 같으면 먼저 만든 것이 먼저다 — 한 사람이 여럿을 줄 세워도 다른 사람이 그 뒤에서 다 기다리지 않는다. 다른 워커가 잡은 행은 기다리지 않고 건너뛴다 —
     * 잠금 시한 -2 가 {@code for update of … skip locked} 로 나간다. 잠근 행은 이 트랜잭션이 끝날 때까지 다른 워커가 집지 못한다.
     *
     * @param retranscribingSince 이 뒤에 줄 세운 다시 받아쓰기가 끝나지 않은 회차는 집지 않는다
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            select r.id as id, r.readingSessionId as readingSessionId, r.attemptCount as attemptCount, r.releaseCount as releaseCount
            from ReadingPronunciationReportEntity r
            where (r.status = 'queued' or (r.status = 'running' and r.leaseUntil < :now)) and r.attemptCount < :maxAttempts
              and (r.retryAt is null or r.retryAt <= :now)
              and not exists (select 1 from ReadingRecordingRetranscriptEntity q join ReadingRecordingEntity rec on rec.id = q.recordingId
                  where rec.readingSessionId = r.readingSessionId and q.status in ('queued', 'running')
                    and q.createdAt > :retranscribingSince)
            order by (select count(*) from ReadingPronunciationReportEntity mine
                      where mine.userId = r.userId and mine.status <> 'queued' and mine.updatedAt > :since), r.createdAt
            """)
    List<Claimable> lockNext(Instant now, int maxAttempts, Instant retranscribingSince, Instant since, Limit limit);

    /** {@link #lockNext} 로 잠근 행에 임대를 적고 시도 수를 하나 올린다. 앞 시도의 진행은 비운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingPronunciationReportEntity r
            set r.status = 'running', r.leaseToken = :token, r.leaseUntil = :until, r.attemptCount = r.attemptCount + 1,
                r.retryAt = null, r.progressDone = null, r.progressTotal = null, r.updatedAt = :now
            where r.id = :id
            """)
    int lease(UUID id, UUID token, Instant until, Instant now);

    /** 임대를 쥔 running 행에 채점 진행을 적는다. 상태 전이가 아니라 {@code updated_at} 은 두고 간다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingPronunciationReportEntity r
            set r.progressDone = :done, r.progressTotal = :total
            where r.id = :id and r.leaseToken = :token and r.status = 'running'
            """)
    int progress(UUID id, UUID token, int done, int total);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingPronunciationReportEntity r
            set r.status = :status, r.modelVersion = :model, r.result = :result, r.failure = null, r.leaseToken = null,
                r.leaseUntil = null, r.lineScores = null, r.updatedAt = :now
            where r.id = :id and r.leaseToken = :token and r.status = 'running'
            """)
    int complete(UUID id, UUID token, String status, String model, String result, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingPronunciationReportEntity r
            set r.status = :status, r.failure = :failure, r.leaseToken = null, r.leaseUntil = null, r.updatedAt = :now
            where r.id = :id and r.leaseToken = :token and r.status = 'running'
            """)
    int fail(UUID id, UUID token, String status, String failure, Instant now);

    @Query("select r.lineScores from ReadingPronunciationReportEntity r where r.id = :id")
    Optional<String> lineScores(UUID id);

    /** 임대를 쥔 running 행에 채점한 줄을 적는다. 진행처럼 {@code updated_at} 은 두고 간다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingPronunciationReportEntity r set r.lineScores = :lineScores
            where r.id = :id and r.leaseToken = :token and r.status = 'running'
            """)
    int saveLines(UUID id, UUID token, String lineScores);

    /** 닫힌 보고서의 채점한 줄을 비운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ReadingPronunciationReportEntity r set r.lineScores = null where r.id = :id and r.status = 'failed'")
    int clearLines(UUID id);

    /** 다시 줄 세우고 시도 수를 하나 되돌린다(0 아래로 가지 않는다). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingPronunciationReportEntity r
            set r.status = 'queued', r.failure = :failure, r.attemptCount = greatest(r.attemptCount - 1, 0), r.releaseCount = :releases,
                r.retryAt = :retryAt, r.lineScores = :lineScores, r.leaseToken = null, r.leaseUntil = null, r.updatedAt = :now
            where r.id = :id and r.leaseToken = :token and r.status = 'running'
            """)
    int release(UUID id, UUID token, String failure, String lineScores, int releases, Instant retryAt, Instant now);
}
