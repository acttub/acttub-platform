package com.acttub.actingapi.operation;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.account.profile.app.YearOldRecords;
import com.acttub.actingapi.platform.ledger.AiJobLedger;
import com.acttub.actingapi.platform.ledger.LeaseOwnershipException;
import com.acttub.actingapi.platform.persistence.NativeTuples;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code ai_jobs} 장부의 Postgres 구현 (V14). lease 상태 전이는 옛 {@code external_operations} 와 <b>같은
 * 계약</b>이다(CONTRACT §5-7). 옛 원장을 집던 선점({@code ExternalOperationClaimer})은 SOMA-1140 에서 지웠다.
 *
 * <p>선점은 잠가 읽기와 임대 적기 두 문장이다 — {@code FOR UPDATE SKIP LOCKED} 로 한 행을 잠가 고르고, 같은 트랜잭션에서
 * 토큰과 시한을 박는다. 잠근 행은 커밋까지 다른 워커가 건너뛰므로 두 워커가 같은 작업을 함께 집지 못하고, 읽은 시도 수에
 * 하나 더한 값이 방금 쓴 값이다. 집은 워커가 죽어도 시한이 지나면 다시 집힌다(apps/api/CONTRACT.md §5-9 「작업을 집는 문장」).
 *
 * <p>완료·실패·놓기는 <b>토큰이 그대로일 때만</b> 통한다. 시한이 지났어도 아직 아무도 재선점하지 않았으면
 * 받아들이고, 토큰이 바뀌었으면 {@link LeaseOwnershipException} 으로 전체를 되돌린다.
 *
 * <p><b>작업의 상태를 바꾸는 문장은 이 파일에만 둔다.</b> 허용되는 길은 {@code AiJobStatusTransition} 에 있다
 * ({@code StateTransitionTest}). 문장은 {@code AiJobEntity} 의 JPQL 이고, 다른 기능의 표를 한 문장에서 읽는 세 자리만 native 다.
 */
@Repository
class PostgresAiJobLedger implements AiJobLedger, YearOldRecords {
    /** 차례를 정할 때 그 사람이 먼저 맡긴 일로 세는 범위. 이만큼 기다린 일은 앞일을 세지 않아 먼저 온 순서로 돌아간다. */
    private static final Duration TURN_WINDOW = Duration.ofHours(1);

    /** 잠글 수 없는 행을 건너뛰는 잠금 시한 값(Hibernate 의 {@code SKIP_LOCKED}). */
    private static final String LOCK_TIMEOUT = "jakarta.persistence.lock.timeout";
    private static final int SKIP_LOCKED = -2;

    private final EntityManager entityManager;
    private final TransactionTemplate transaction;

    PostgresAiJobLedger(EntityManager entityManager, PlatformTransactionManager transactionManager) {
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** 집어 둔 작업 한 행. 같은 트랜잭션에서 고치므로 엔티티가 아니라 값으로 읽는다. */
    record Picked(UUID id, UUID userId, UUID targetId, int attemptCount, Integer memoryEpoch) {
    }

    @Override
    public UUID enqueue(UUID userId, String kind, UUID targetId, UUID requestId, String fingerprint, Instant now) {
        UUID id = UUID.randomUUID();
        entityManager.createQuery("""
                insert into AiJobEntity (id, userId, kind, targetId, requestId, requestFingerprint, status, attemptCount,
                                         createdAt, updatedAt)
                values (:id, :userId, :kind, :targetId, :requestId, :fingerprint, 'pending', 0, :now, :now)
                """)
                .setParameter("id", id)
                .setParameter("userId", userId)
                .setParameter("kind", kind)
                .setParameter("targetId", targetId)
                .setParameter("requestId", requestId)
                .setParameter("fingerprint", fingerprint)
                .setParameter("now", now)
                .executeUpdate();
        return id;
    }

    /**
     * {@code INSERT … SELECT FROM users} 인 것은 탈퇴한 계정에 작업이 다시 생기지 않게 하려는 것이다. 한 문장에서 다른
     * 기능(auth)의 {@code users} 를 읽고 기억 세대를 적어 native 로 남았다.
     */
    @Override
    public boolean enqueueForActiveAccount(
            UUID userId, String kind, UUID targetId, UUID requestId, String fingerprint, Instant now) {
        return !NativeTuples.list(entityManager.createNativeQuery("""
                WITH inserted AS (
                    INSERT INTO ai_jobs(id,user_id,kind,target_id,request_id,request_fingerprint,
                                        status,memory_epoch,created_at,updated_at)
                    SELECT :id,u.id,:kind,:targetId,:requestId,CAST(:fingerprint AS bpchar),
                           'pending',u.memory_epoch,:now,:now
                    FROM users u
                    WHERE u.id=:userId AND u.status='active'
                    ON CONFLICT (user_id,request_id) DO NOTHING
                    RETURNING id
                )
                SELECT id FROM inserted
                """, Tuple.class)
                .setParameter("id", UUID.randomUUID())
                .setParameter("kind", kind)
                .setParameter("targetId", targetId)
                .setParameter("requestId", requestId)
                .setParameter("fingerprint", fingerprint)
                .setParameter("userId", userId)
                .setParameter("now", now.atOffset(ZoneOffset.UTC))).isEmpty();
    }

    @Override
    public int cancel(String kind, UUID targetId, Instant now) {
        return entityManager.createQuery("""
                update AiJobEntity j
                set j.status = 'failed', j.failureReason = 'cancelled',
                    j.leaseToken = null, j.leaseExpiresAt = null, j.updatedAt = :now
                where j.targetId = :targetId
                  and j.kind = :kind
                  and j.status in ('pending', 'running')
                """)
                .setParameter("now", now)
                .setParameter("targetId", targetId)
                .setParameter("kind", kind)
                .executeUpdate();
    }

    @Override
    public int countEnqueuedSince(UUID userId, String kind, Instant since) {
        return entityManager.createQuery(
                        "select count(*) from AiJobEntity j where j.userId = :userId and j.kind = :kind and j.createdAt >= :since",
                        Long.class)
                .setParameter("userId", userId)
                .setParameter("kind", kind)
                .setParameter("since", since)
                .getSingleResult()
                .intValue();
    }

    @Override
    public Optional<Requested> findRequest(UUID userId, UUID requestId) {
        return entityManager.createQuery("""
                        select new com.acttub.actingapi.platform.ledger.AiJobLedger$Requested(j.kind, j.requestFingerprint)
                        from AiJobEntity j where j.userId = :userId and j.requestId = :requestId
                        """, Requested.class)
                .setParameter("userId", userId)
                .setParameter("requestId", requestId)
                .getResultList().stream().findFirst();
    }

    @Override
    public int attemptCount(UUID jobId) {
        return entityManager.createQuery("select j.attemptCount from AiJobEntity j where j.id = :jobId", Integer.class)
                .setParameter("jobId", jobId)
                .getSingleResult();
    }

    @Override
    public String lockStatus(UUID jobId) {
        return entityManager.createQuery("select j.status from AiJobEntity j where j.id = :jobId", String.class)
                .setParameter("jobId", jobId)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getSingleResult();
    }

    @Override
    public Claimed claimNext(String kind, UUID leaseToken, Duration lease, Instant now, boolean reclaimExpired) {
        return transaction.execute(tx -> {
            List<Picked> picked = entityManager.createQuery("""
                    select new com.acttub.actingapi.operation.PostgresAiJobLedger$Picked(
                           j.id, j.userId, j.targetId, j.attemptCount, j.memoryEpoch)
                    from AiJobEntity j
                    where j.kind = :kind
                      and (j.status = 'pending' or (:reclaim = true and j.status = 'running' and j.leaseExpiresAt < :now))
                      and j.attemptCount < :maxAttempts
                    order by (select count(e) from AiJobEntity e
                              where e.kind = j.kind and e.userId = j.userId
                                and e.createdAt > :recent and e.createdAt < j.createdAt),
                             case when j.attemptCount = 0 then j.createdAt else j.updatedAt end,
                             j.id
                    """, Picked.class)
                    .setParameter("recent", now.minus(TURN_WINDOW))
                    .setParameter("kind", kind)
                    .setParameter("reclaim", reclaimExpired)
                    .setParameter("now", now)
                    .setParameter("maxAttempts", MAX_ATTEMPTS)
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .setHint(LOCK_TIMEOUT, SKIP_LOCKED)
                    .setMaxResults(1)
                    .getResultList();
            if (picked.isEmpty()) {
                return null;
            }
            Picked job = picked.getFirst();
            entityManager.createQuery("""
                    update AiJobEntity j
                    set j.status = 'running',
                        j.attemptCount = j.attemptCount + 1,
                        j.leaseToken = :leaseToken,
                        j.leaseExpiresAt = :leaseExpiresAt,
                        j.updatedAt = :now
                    where j.id = :id
                    """)
                    .setParameter("leaseToken", leaseToken)
                    .setParameter("leaseExpiresAt", now.plus(lease))
                    .setParameter("now", now)
                    .setParameter("id", job.id())
                    .executeUpdate();
            return new Claimed(job.id(), job.userId(), job.targetId(), job.attemptCount() + 1, job.memoryEpoch());
        });
    }

    /**
     * 지금 집을 수 있는 작업(대기 중이거나 lease 가 지난 실행 중)이 기다리기 시작한 가장 이른 시각. 대기 중이면 대기로 들어간
     * 시각, 실행 중이면 lease 가 끝난 시각이다. 어느 종류든 lease 가 지난 작업을 다시 집는다. 없으면 {@code null}.
     * 지운 챌린지 AI 리포트의 옛 작업은 집을 워커가 없어 세지 않는다. 세면 대기 경보가 풀리지 않는다.
     */
    Instant oldestClaimableSince(Instant now) {
        return entityManager.createQuery("""
                        select min(case when j.status = 'pending' then j.updatedAt else j.leaseExpiresAt end)
                        from AiJobEntity j
                        where (j.status = 'pending' or (j.status = 'running' and j.leaseExpiresAt < :now))
                          and j.attemptCount < :maxAttempts
                          and j.kind <> 'challenge_report'
                        """, Instant.class)
                .setParameter("now", now)
                .setParameter("maxAttempts", MAX_ATTEMPTS)
                .getSingleResult();
    }

    @Override
    public boolean extendLease(UUID jobId, UUID leaseToken, Duration lease, Instant now) {
        return transaction.execute(tx -> entityManager.createQuery("""
                update AiJobEntity j
                set j.leaseExpiresAt = greatest(j.leaseExpiresAt, :leaseExpiresAt), j.updatedAt = :now
                where j.id = :jobId
                  and j.status = 'running'
                  and j.leaseToken = :leaseToken
                """)
                .setParameter("leaseExpiresAt", now.plus(lease))
                .setParameter("now", now)
                .setParameter("jobId", jobId)
                .setParameter("leaseToken", leaseToken)
                .executeUpdate()) > 0;
    }

    @Override
    public boolean succeed(UUID jobId, UUID leaseToken, Instant now) {
        return close(jobId, leaseToken, """
                update AiJobEntity j
                set j.status = 'succeeded', j.failureReason = :reason,
                    j.leaseToken = null, j.leaseExpiresAt = null, j.updatedAt = :now
                where j.id = :jobId
                  and j.status = 'running'
                  and (j.leaseToken = :leaseToken or j.leaseToken is null)
                """, null, now);
    }

    @Override
    public boolean fail(UUID jobId, UUID leaseToken, String reason, Instant now) {
        return close(jobId, leaseToken, """
                update AiJobEntity j
                set j.status = 'failed', j.failureReason = :reason,
                    j.leaseToken = null, j.leaseExpiresAt = null, j.updatedAt = :now
                where j.id = :jobId
                  and j.status = 'running'
                  and (j.leaseToken = :leaseToken or j.leaseToken is null)
                """, reason, now);
    }

    /**
     * 탈퇴한 계정의 끝나지 않은 작업을 닫는다(사유 {@code account_deactivated}). lease 를 떼므로 돌던 워커의 완료는 저장되지
     * 않고, 결과 본문도 비운다. 트랜잭션을 열지 않는다 — 계정을 닫는 트랜잭션에 참여한다.
     */
    void failAllOfClosedAccount(UUID userId, Instant now) {
        entityManager.createQuery("""
                update AiJobEntity j
                set j.status = 'failed', j.failureReason = 'account_deactivated',
                    j.leaseToken = null, j.leaseExpiresAt = null, j.result = null, j.updatedAt = :now
                where j.userId = :userId
                  and j.status in ('pending', 'running')
                """)
                .setParameter("now", now)
                .setParameter("userId", userId)
                .executeUpdate();
    }

    /**
     * 지우는 연습 묶음의 끝나지 않은 작업을 닫고(사유 {@code practice_deleted}), 그 묶음의 작업 행을 보관 계정에 넘긴다. 그
     * 사람의 다른 연습에서 돌던 기억 갱신은 지운 연습의 내용을 이미 읽었을 수 있어 대기로 돌린다 — 다음 워커가 다시 읽는다.
     * 작업의 대상은 회차이거나 그 회차의 코치 대화다 — 대화는 한 문장 안에서 코치의 테이블을 읽어 고르므로 두 문장은 native 로
     * 남았다(먼저 읽으면 문장이 늘어 {@code AccountLifecycleFreezeIT} 가 받지 않는다). 트랜잭션을 열지 않는다 — 연습을 지우는
     * 트랜잭션에 참여한다.
     */
    void failAndHandOverOfDeletedPractices(UUID userId, List<UUID> practiceIds, UUID keeper, Instant now) {
        entityManager.createNativeQuery("""
                UPDATE ai_jobs
                SET status='failed',failure_reason='practice_deleted',
                    lease_token=NULL,lease_expires_at=NULL,result=NULL,updated_at=:now
                WHERE user_id=:userId
                  AND status IN ('pending','running')
                  AND (target_id IN (:practiceIds)
                       OR target_id IN (SELECT id FROM coach_conversations WHERE practice_id IN (:practiceIds)))
                """)
                .setParameter("now", now.atOffset(ZoneOffset.UTC))
                .setParameter("userId", userId)
                .setParameter("practiceIds", practiceIds)
                .executeUpdate();
        entityManager.createNativeQuery("""
                UPDATE ai_jobs
                SET user_id=:keeper,updated_at=:now
                WHERE user_id=:userId
                  AND (target_id IN (:practiceIds)
                       OR target_id IN (SELECT id FROM coach_conversations WHERE practice_id IN (:practiceIds)))
                """)
                .setParameter("keeper", keeper)
                .setParameter("now", now.atOffset(ZoneOffset.UTC))
                .setParameter("userId", userId)
                .setParameter("practiceIds", practiceIds)
                .executeUpdate();
        entityManager.createQuery("""
                update AiJobEntity j
                set j.status = 'pending', j.leaseToken = null, j.leaseExpiresAt = null, j.updatedAt = :now
                where j.userId = :userId
                  and j.kind = 'memory_update'
                  and j.status = 'running'
                """)
                .setParameter("now", now)
                .setParameter("userId", userId)
                .executeUpdate();
    }

    @Override
    public void release(UUID jobId, UUID leaseToken, String reason, Instant now) {
        // ⚠ attempt_count 를 되돌리지 않는다(§5-7) — 되돌리면 같은 작업이 영원히 돈다.
        close(jobId, leaseToken, """
                update AiJobEntity j
                set j.status = 'pending', j.failureReason = :reason,
                    j.leaseToken = null, j.leaseExpiresAt = null, j.updatedAt = :now
                where j.id = :jobId
                  and j.status = 'running'
                  and (j.leaseToken = :leaseToken or j.leaseToken is null)
                """, reason, now);
    }

    /**
     * HQL 에 {@code RETURNING} 이 없어 닫을 행을 잠가 읽은 뒤 그 id 로 닫는다. 잠가 읽기는 native {@code UPDATE} 처럼 다른
     * 트랜잭션이 잡은 행을 기다렸다가 조건을 다시 보고, 잠근 행은 커밋까지 바뀌지 않는다. 닫을 것이 없으면 읽기 한 문장이다.
     */
    @Override
    public List<UUID> failExhausted(String kind, Instant now) {
        return transaction.execute(tx -> {
            List<UUID> exhausted = entityManager.createQuery("""
                    select j.id from AiJobEntity j
                    where j.kind = :kind
                      and (j.status = 'pending' or (j.status = 'running' and j.leaseExpiresAt < :now))
                      and j.attemptCount >= :maxAttempts
                    """, UUID.class)
                    .setParameter("kind", kind)
                    .setParameter("now", now)
                    .setParameter("maxAttempts", MAX_ATTEMPTS)
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .getResultList();
            if (exhausted.isEmpty()) {
                return exhausted;
            }
            entityManager.createQuery("""
                    update AiJobEntity j
                    set j.status = 'failed', j.failureReason = coalesce(j.failureReason, 'max_attempts'),
                        j.leaseToken = null, j.leaseExpiresAt = null, j.updatedAt = :now
                    where j.id in :ids
                      and j.status in ('pending', 'running')
                    """)
                    .setParameter("now", now)
                    .setParameter("ids", exhausted)
                    .executeUpdate();
            return exhausted;
        });
    }

    /**
     * 끝난 기억 갱신 작업만 지운다. 나머지 종류는 남긴다 — 분석은 회차 화면이 상태와 실패 사유를 읽고, 챌린지 리포트와 대본
     * 나누기는 작업 행을 지우면 리포트와 나누기 요청이 함께 지워진다(외래 키가 {@code ON DELETE CASCADE} 다).
     */
    @Override
    public int deleteBefore(Instant before) {
        return transaction.execute(tx -> entityManager.createQuery("""
                delete from AiJobEntity j
                where j.kind = 'memory_update' and j.status in ('succeeded', 'failed') and j.updatedAt < :before
                """)
                .setParameter("before", before)
                .executeUpdate());
    }

    /**
     * 토큰이 아직 내 것인지를 바꾸는 문장이 함께 본다 — 따로 읽고 바꾸면 그 사이에 다른 워커가 집은 작업을 닫는다. 한 행도 바꾸지
     * 못했을 때만 까닭을 읽는다. 상태 값은 문장에 글자 그대로 적는다 — 어느 길로 넘어가는지 문장에서 읽히게
     * ({@code StateTransitionTest}).
     */
    private boolean close(UUID jobId, UUID leaseToken, String statement, String reason, Instant now) {
        boolean closed = transaction.execute(tx -> entityManager.createQuery(statement)
                .setParameter("reason", reason)
                .setParameter("now", now)
                .setParameter("jobId", jobId)
                .setParameter("leaseToken", leaseToken)
                .executeUpdate()) > 0;
        if (!closed) {
            requireOwnedLease(jobId, leaseToken);
        }
        return closed;
    }

    /**
     * 그 작업의 lease 가 아직 이 워커의 것인가. 시한이 지났어도 <b>아무도 재선점하지 않았으면</b> 그대로다 —
     * 토큰이 바뀌었을 때만 거절한다(§5-7).
     */
    private void requireOwnedLease(UUID jobId, UUID leaseToken) {
        List<UUID> rows = entityManager.createQuery("select j.leaseToken from AiJobEntity j where j.id = :jobId", UUID.class)
                .setParameter("jobId", jobId)
                .getResultList();
        if (rows.isEmpty()) {
            return;
        }
        UUID current = rows.getFirst();
        if (current != null && !current.equals(leaseToken)) {
            throw new LeaseOwnershipException("ai_jobs lease was reclaimed: " + jobId);
        }
    }
}
