package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * {@code script_cocreations} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). 겹친 생성은 (사람, 요청 id) 유일 제약이, 겹친
 * 수정은 조건부 UPDATE 한 문장이 가른다 — 영향 행 수가 승패다.
 */
interface ScriptCocreationJpaRepository extends Repository<ScriptCocreationEntity, UUID> {

    /**
     * @param versions 버전 배열 JSON. {@code null} 이면 아직 만드는 중이다
     * @param currentVersion 1부터 센 지금 버전
     * @param scriptId 확정해 저장한 대본. 대본이 지워지면 {@code null} 로 돌아간다
     */
    record Row(
            UUID id,
            UUID requestId,
            String conditions,
            String versions,
            int currentVersion,
            int revisionsUsed,
            String model,
            Instant busySince,
            UUID scriptId,
            Instant createdAt) {

        public boolean ready() {
            return versions != null;
        }
    }

    String ROW = """
            select new com.acttub.actingapi.reading.reading.ScriptCocreationJpaRepository$Row(
                   c.id, c.requestId, c.conditions, c.versions, c.currentVersion, c.revisionsUsed, c.model,
                   c.busySince, c.scriptId, c.createdAt)
            from ScriptCocreationEntity c
            """;

    @Query(ROW + "where c.id = :id and c.userId = :userId")
    Row find(UUID id, UUID userId);

    @Query(ROW + """
            where c.userId = :userId and c.createdAt > :since and c.scriptId is null
              and c.currentVersion >= 0 and (c.versions is not null or c.createdAt > :staleBefore)
            order by c.createdAt desc, c.id desc
            limit 1
            """)
    Row pending(UUID userId, Instant since, Instant staleBefore);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(ROW + "where c.id = :id and c.userId = :userId")
    Row lock(UUID id, UUID userId);

    @Query(ROW + "where c.userId = :userId and c.requestId = :requestId")
    Row findByRequest(UUID userId, UUID requestId);

    @Query("""
            select count(*) from ScriptCocreationEntity c
            where c.userId = :userId and c.createdAt >= :since and c.currentVersion >= 0
            """)
    long countSince(UUID userId, Instant since);

    @Query("""
            select count(*) from ScriptCocreationEntity c
            where c.userId = :userId and c.createdAt >= :since and c.currentVersion < 0
            """)
    long failedSince(UUID userId, Instant since);

    @Query("""
            select c.conditions from ScriptCocreationEntity c
            where c.userId = :userId and c.conditions is not null
            order by c.createdAt desc
            """)
    List<String> recentConditions(UUID userId, Limit limit);

    /** 같은 (사람, 요청 id) 가 있으면 0행이다. 함께 넣는 다른 트랜잭션이 있으면 그 커밋을 기다렸다가 판정한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ScriptCocreationEntity (id, userId, requestId, createdAt, updatedAt)
            values (:id, :userId, :requestId, :now, :now)
            on conflict (userId, requestId) do nothing
            """)
    int insertPending(UUID id, UUID userId, UUID requestId, Instant now);

    /** 실패한 줄은 자기 id 를 요청 id 로 삼아 원래 요청 id 를 놓는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ScriptCocreationEntity c set c.requestId = c.id, c.currentVersion = -1 where c.id = :id and c.versions is null")
    int fail(UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ScriptCocreationEntity (id, userId, requestId, currentVersion, createdAt, updatedAt)
            values (:id, :userId, :id, -1, :now, :now)
            """)
    int addFailed(UUID id, UUID userId, Instant now);

    /** 만드는 중인 줄에만 쓴다. 그사이 멈춘 것으로 보고 실패로 바꾼 줄이면 0행이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptCocreationEntity c
            set c.conditions = :conditions, c.versions = :versions, c.currentVersion = 1, c.model = :model, c.updatedAt = :now
            where c.id = :id and c.versions is null and c.currentVersion = 0
            """)
    int complete(UUID id, String conditions, String versions, String model, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptCocreationEntity c
            set c.busySince = :now, c.updatedAt = :now
            where c.id = :id and c.userId = :userId and c.versions is not null and c.currentVersion = :version
              and c.scriptId is null and c.revisionsUsed < :revisionLimit
              and (c.busySince is null or c.busySince < :staleBefore)
            """)
    int claim(UUID userId, UUID id, int version, int revisionLimit, Instant now, Instant staleBefore);

    /** {@code since} 에 켠 표시만 끈다 — 늦게 끝난 앞 수정이 새 수정의 표시를 끄지 않게 한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ScriptCocreationEntity c set c.busySince = null where c.id = :id and c.busySince = :since")
    int release(UUID id, Instant since);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptCocreationEntity c
            set c.versions = :versions, c.currentVersion = :currentVersion, c.revisionsUsed = c.revisionsUsed + 1,
                c.busySince = null, c.updatedAt = :now
            where c.id = :id and c.scriptId is null and c.busySince = :since
            """)
    int appendVersion(UUID id, Instant since, String versions, int currentVersion, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptCocreationEntity c
            set c.currentVersion = :version, c.updatedAt = :now
            where c.id = :id and c.userId = :userId and c.versions is not null and c.scriptId is null and c.busySince is null
            """)
    int restore(UUID userId, UUID id, int version, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptCocreationEntity c set c.scriptId = :scriptId, c.updatedAt = :now
            where c.id = :id and c.userId = :userId
            """)
    int linkScript(UUID userId, UUID id, UUID scriptId, Instant now);
}
