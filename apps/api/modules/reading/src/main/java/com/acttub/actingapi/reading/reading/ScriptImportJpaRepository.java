package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 대본 나누기 요청. 작업 상태와 계정 상태는 각각 한 문장에서 함께 읽는다. */
interface ScriptImportJpaRepository extends Repository<ScriptImportEntity, UUID> {

    /** 같은 요청 id 로 이미 접수한 요청. */
    record Replay(UUID id, String requestFingerprint) {
    }

    @Query("""
            select new com.acttub.actingapi.reading.reading.ScriptImportJpaRepository$Replay(i.id, i.requestFingerprint)
            from ScriptImportEntity i where i.userId = :userId and i.requestId = :requestId
            """)
    Optional<Replay> byRequest(UUID userId, UUID requestId);

    /** 나누기를 시작한 요청을 적는다. 글은 대본에 있어 요청에는 남기지 않는다. {@code failure} 는 끝을 못 적었을 때 남는 까닭이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ScriptImportEntity (id, userId, requestId, requestFingerprint, title, source, rawText, rawHash,
                                            failure, skipScriptCheck, uploadId, doneLines, totalLines, createdAt, updatedAt)
            values (:id, :userId, :requestId, :fingerprint, :title, :source, '', :rawHash,
                    :failure, :skipScriptCheck, :uploadId, 0, 0, :now, :now)
            """)
    int insert(UUID id, UUID userId, UUID requestId, String fingerprint, String title, String source, String rawHash,
            String failure, boolean skipScriptCheck, UUID uploadId, Instant now);

    /** 나눈 결과를 적어 요청을 끝낸다. {@code lines} 는 나눈 대본의 줄 수다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptImportEntity i set i.jobId = :jobId, i.scriptId = :scriptId, i.failure = :failure,
                   i.doneLines = :lines, i.totalLines = :lines, i.updatedAt = :now
            where i.id = :id
            """)
    int finish(UUID id, UUID jobId, UUID scriptId, String failure, int lines, Instant now);

    /** 하루 한도에 세는 요청 — 모델을 쓸 대본을 만들었거나, 나누지 못했거나, 나누는 중인 것. 끝난 예시 대본은 작업도 실패도 없어 빠진다. */
    @Query("""
            select count(*) from ScriptImportEntity i
            where i.userId = :userId and i.createdAt >= :since and (i.jobId is not null or i.failure is not null)
            """)
    long splitsSince(UUID userId, Instant since);

    /** 닫힌 작업들의 요청 가운데 아직 끝나지 않은 것을 failed 로 닫는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptImportEntity i set i.failure = 'failed', i.rawText = '', i.updatedAt = :now
            where i.jobId in :jobs and i.scriptId is null and i.failure is null
            """)
    int failOfJobs(Collection<UUID> jobs, Instant now);

    record Status(UUID id, int doneLines, int totalLines, UUID scriptId, String failure, String jobStatus) {
    }

    @NativeQuery("""
            SELECT i.id,i.done_lines,i.total_lines,i.script_id,i.failure,j.status AS job_status
            FROM script_imports i LEFT JOIN ai_jobs j ON j.id=i.job_id
            WHERE i.id=:id AND i.user_id=:userId
            """)
    Status status(UUID id, UUID userId);

    @NativeQuery("""
            SELECT s.id FROM script_imports i
            JOIN scripts s ON s.id=i.script_id AND s.user_id=i.user_id
            JOIN users u ON u.id=i.user_id
            WHERE i.id=:id AND i.job_id=:job AND u.status='active'
            """)
    UUID activeScript(UUID id, UUID job);
}
