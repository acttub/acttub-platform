package com.acttub.actingapi.reading.reading.adapter.db;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.schema.ScriptImportEntity;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * {@code script_imports} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). 작업({@code ai_jobs})을 함께 읽는 문장은
 * 저장소의 native SQL 에 있다.
 */
interface ScriptImportJpaRepository extends Repository<ScriptImportEntity, UUID> {

    /** 같은 요청 id 로 이미 접수한 요청. */
    interface Replay {
        UUID getId();

        String getRequestFingerprint();
    }

    @Query("""
            select i.id as id, i.requestFingerprint as requestFingerprint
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

    /** 이관 — 게스트의 나누기 요청을 회원에게 옮긴다. 회원이 같은 요청 id 를 갖고 있으면 게스트 쪽은 자기 id 를 요청 id 로 삼는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptImportEntity guest
            set guest.userId = :to,
                guest.requestId = case when exists (select 1 from ScriptImportEntity member
                                                    where member.userId = :to and member.requestId = guest.requestId)
                                       then guest.id else guest.requestId end
            where guest.userId = :from
            """)
    int reassign(UUID from, UUID to);
}
