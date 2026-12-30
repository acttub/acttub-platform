package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.ReadingAdvance;
import com.acttub.actingapi.platform.schema.ReadingMode;
import com.acttub.actingapi.platform.schema.ReadingSessionStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import tools.jackson.databind.JsonNode;

/** {@code reading_sessions} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). 잠그는 조회는 방언 덕에 {@code for update} 로 나간다(§5-2). */
interface ReadingSessionJpaRepository extends Repository<ReadingSessionEntity, UUID>, CompletedReadings {

    /** 회차의 대본과 구간, 내 배역, 지금 줄(끝난 회차면 {@code null}). */
    record Range(UUID scriptId, UUID startLineId, UUID endLineId, UUID[] myCharacterIds, UUID currentLineId) {
    }

    @Query("""
            select new com.acttub.actingapi.reading.reading.ReadingSessionJpaRepository$Range(rs.scriptId, rs.startLineId, rs.endLineId,
                   rs.myCharacterIds, rs.currentLineId)
            from ReadingSessionEntity rs
            where rs.id = :sessionId and rs.userId = :userId
            """)
    Optional<Range> range(UUID sessionId, UUID userId);

    /** 지금 읽는 줄. 끝난 회차면 비어 있다. */
    @Query("select rs.currentLineId from ReadingSessionEntity rs where rs.id = :sessionId and rs.userId = :userId")
    Optional<UUID> currentLine(UUID sessionId, UUID userId);

    /** 카드에 쓰는 회차의 칸. 대사 번호·내 대사 수·배역 이름은 대본 줄과 배역을 한 번 읽어 센다. */
    record Card(UUID id, ReadingSessionStatus status, int elapsedSeconds, Instant startedAt, Instant endedAt, UUID startLineId,
            UUID endLineId, UUID currentLineId, UUID[] myCharacterIds) {
    }

    /** 카드에 회차의 속성과 진행, 회차 번호를 더한 것. */
    record Detail(Card card, UUID scriptId, ReadingMode mode, ReadingAdvance advance, Boolean record, long progressSeq,
            JsonNode lineResults, JsonNode lineSaid, long ordinal) {
    }

    String CARD = """
            new com.acttub.actingapi.reading.reading.ReadingSessionJpaRepository$Card(
                   rs.id, rs.status, rs.elapsedSeconds, rs.startedAt, rs.endedAt, rs.startLineId, rs.endLineId,
                   rs.currentLineId, rs.myCharacterIds)
            """;

    @Query("select new com.acttub.actingapi.reading.reading.ReadingSessionJpaRepository$Detail(" + CARD + """
                   , rs.scriptId, rs.mode, rs.advance, rs.record, rs.progressSeq, rs.lineResults, rs.lineSaid,
                   (select count(*) from ReadingSessionEntity o
                    where o.scriptId = rs.scriptId and (o.startedAt, o.id) <= (rs.startedAt, rs.id)))
            from ReadingSessionEntity rs
            where rs.id = :sessionId and rs.userId = :userId
            """)
    Optional<Detail> detail(UUID sessionId, UUID userId);

    @Query("select " + CARD + """
            from ReadingSessionEntity rs
            where rs.scriptId = :scriptId and rs.userId = :userId
            order by rs.startedAt, rs.id
            """)
    List<Card> cards(UUID scriptId, UUID userId);

    @Query("select count(*) from ReadingSessionEntity rs where rs.scriptId = :scriptId")
    long countOf(UUID scriptId);

    /** 같은 요청 id 로 이미 시작한 회차의 계획. */
    record Planned(UUID id, UUID scriptId, UUID[] myCharacterIds, ReadingMode mode, UUID startLineId, UUID endLineId,
            ReadingAdvance advance, Boolean record) {
    }

    @Query("""
            select new com.acttub.actingapi.reading.reading.ReadingSessionJpaRepository$Planned(
                   rs.id, rs.scriptId, rs.myCharacterIds, rs.mode, rs.startLineId, rs.endLineId, rs.advance, rs.record)
            from ReadingSessionEntity rs
            where rs.userId = :userId and rs.requestId = :requestId
            """)
    Optional<Planned> byRequest(UUID userId, UUID requestId);

    /** 진행 중·시작 줄에서·0초·순번 0·빈 결과로 시작한다. 말한 것({@code line_said})은 DB 기본값(빈 객체)이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ReadingSessionEntity (id, scriptId, userId, requestId, myCharacterIds, mode, startLineId, endLineId,
                                              advance, record, status, currentLineId, elapsedSeconds, progressSeq, lineResults,
                                              startedAt, updatedAt)
            values (:id, :scriptId, :userId, :requestId, :myCharacterIds, :mode, :startLineId, :endLineId,
                    :advance, :record, com.acttub.actingapi.platform.schema.ReadingSessionStatus.IN_PROGRESS, :startLineId, 0, 0,
                    :lineResults, :now, :now)
            """)
    int insert(UUID id, UUID scriptId, UUID userId, UUID requestId, UUID[] myCharacterIds, ReadingMode mode, UUID startLineId,
            UUID endLineId, ReadingAdvance advance, boolean record, JsonNode lineResults, Instant now);

    /** 진행 저장이 잠가 읽는 지금 값. */
    record ProgressState(UUID scriptId, ReadingSessionStatus status, UUID startLineId, UUID endLineId, UUID currentLineId,
            int elapsedSeconds, long progressSeq, JsonNode lineResults, JsonNode lineSaid) {
    }

    /** 같은 회차의 진행 저장이 여기서 줄을 선다. 방언 덕에 {@code for update} 로 나간다(§5-2). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select new com.acttub.actingapi.reading.reading.ReadingSessionJpaRepository$ProgressState(
                   rs.scriptId, rs.status, rs.startLineId, rs.endLineId, rs.currentLineId, rs.elapsedSeconds,
                   rs.progressSeq, rs.lineResults, rs.lineSaid)
            from ReadingSessionEntity rs
            where rs.id = :sessionId and rs.userId = :userId
            """)
    Optional<ProgressState> lockProgress(UUID sessionId, UUID userId);

    /** @param complete 완료 저장이면 끝난 시각을 적는다. 아니면 그대로 둔다 */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingSessionEntity rs
            set rs.currentLineId = :currentLineId, rs.elapsedSeconds = :elapsedSeconds, rs.progressSeq = :progressSeq,
                rs.lineResults = :lineResults, rs.lineSaid = :lineSaid, rs.status = :status,
                rs.endedAt = case when :complete = true then :now else rs.endedAt end, rs.updatedAt = :now
            where rs.id = :sessionId
            """)
    int saveProgress(UUID sessionId, UUID currentLineId, int elapsedSeconds, long progressSeq, JsonNode lineResults,
            JsonNode lineSaid, ReadingSessionStatus status, boolean complete, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ReadingSessionEntity rs where rs.id = :sessionId")
    int delete(UUID sessionId);

    @Query("select rs.status from ReadingSessionEntity rs where rs.id = :sessionId and rs.userId = :userId")
    Optional<ReadingSessionStatus> statusOf(UUID sessionId, UUID userId);

    @Query("select rs.scriptId from ReadingSessionEntity rs where rs.id = :sessionId and rs.userId = :userId")
    Optional<UUID> scriptOf(UUID sessionId, UUID userId);

    /** 이 회차가 그 사람의 남은 회차 가운데 가장 먼저 시작한 것이면(같은 시각이면 id 가 작은 것) 시작한 시각. 내 회차가 아니거나 없으면 비어 있다. */
    @Query("""
            select s.startedAt from ReadingSessionEntity s
            where s.id = :sessionId and s.userId = :userId
              and not exists (select 1 from ReadingSessionEntity e
                              where e.userId = s.userId and (e.startedAt, e.id) < (s.startedAt, s.id))
            """)
    Optional<Instant> firstStartedAt(UUID userId, UUID sessionId);

    /** 내 대본이고 내 회차가 아직 하나도 없는가. */
    @Query("""
            select exists (select 1 from ScriptEntity s where s.id = :scriptId and s.userId = :userId)
               and not exists (select 1 from ReadingSessionEntity r where r.userId = :userId)
            """)
    boolean noneYetFor(UUID userId, UUID scriptId);

    @Query("select rs.id from ReadingSessionEntity rs where rs.id = :sessionId and rs.userId = :userId")
    Optional<UUID> owned(UUID sessionId, UUID userId);

    /**
     * 그 회차의 구간 안 내 대사 줄(내 배역이 든 함께 말하는 줄 포함)의 소리 낼 글. 상대역 줄·지문·구간 밖·남의 줄이면 비어 있다.
     * native 의 {@code = ANY(배열 칸)} 은 HQL 에 없어 {@code array_contains}({@code @>})로 쓴다.
     */
    @Query("""
            select coalesce(regexp_replace(l.speech, '⟦[a-z][a-z]⟧', ' ', 'g'), l.text)
            from ReadingSessionEntity rs
            join ScriptLineEntity s on s.id = rs.startLineId
            join ScriptLineEntity e on e.id = rs.endLineId
            join ScriptLineEntity l on l.scriptId = rs.scriptId
            where rs.id = :sessionId
              and l.id = :lineId
              and l.kind = com.acttub.actingapi.platform.schema.ScriptLineKind.DIALOGUE
              and l.ordinal between s.ordinal and e.ordinal
              and (array_contains(rs.myCharacterIds, l.characterId)
                   or exists (select 1 from ScriptCharacterEntity lc
                              where lc.id = l.characterId and array_overlaps(lc.memberIds, rs.myCharacterIds)))
            """)
    List<String> myDialogueLine(UUID sessionId, UUID lineId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select rs.id from ReadingSessionEntity rs where rs.id = :sessionId and rs.userId = :userId")
    Optional<UUID> lockOwned(UUID sessionId, UUID userId);

    /** {@code fromLineId} 를 구간 시작·끝·위치로 가리키고 구간이 순번 {@code ordinal} 까지 닿는 회차의 그 자리를 {@code toLineId} 로 옮긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingSessionEntity rs
            set rs.startLineId = case when rs.startLineId = :fromLineId then :toLineId else rs.startLineId end,
                rs.endLineId = case when rs.endLineId = :fromLineId then :toLineId else rs.endLineId end,
                rs.currentLineId = case when rs.currentLineId = :fromLineId then :toLineId else rs.currentLineId end
            where rs.scriptId = :scriptId
              and (rs.startLineId = :fromLineId or rs.endLineId = :fromLineId or rs.currentLineId = :fromLineId)
              and :ordinal <= (select e.ordinal from ScriptLineEntity e where e.id = rs.endLineId)
            """)
    int repoint(UUID scriptId, UUID fromLineId, UUID toLineId, int ordinal);

    /** 구간이 그 줄로 끝나던 회차의 끝을 새 줄로 옮긴다(줄 나누기). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingSessionEntity rs set rs.endLineId = :newEndLineId
            where rs.scriptId = :scriptId and rs.endLineId = :lineId
            """)
    int extendEnd(UUID scriptId, UUID lineId, UUID newEndLineId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ReadingSessionEntity rs where rs.scriptId = :scriptId")
    int deleteOfScript(UUID scriptId);

    @Override
    @Query("""
            select exists (select 1 from ReadingSessionEntity s
                where s.id = :sessionId and s.userId = :userId
                  and s.status = com.acttub.actingapi.platform.schema.ReadingSessionStatus.COMPLETED)
            """)
    boolean completed(UUID userId, UUID sessionId);

    /** 진행 저장에서만 디스크 확정을 기다리지 않는다. 현재 트랜잭션이 끝나면 원래 설정으로 돌아간다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "SET LOCAL synchronous_commit = off", nativeQuery = true)
    void deferCommit();

    record Bounds(int startOrdinal, int endOrdinal) {
    }

    /** 줄의 순번을 읽되 회차 행만 잠근다. HQL 조인은 줄까지 잠근다(CONTRACT §5-9). */
    @NativeQuery("""
            SELECT s.ordinal AS start_ordinal,e.ordinal AS end_ordinal
            FROM reading_sessions rs
            JOIN script_lines s ON s.id=rs.start_line_id
            JOIN script_lines e ON e.id=rs.end_line_id
            WHERE rs.script_id=:scriptId
              AND :lineId IN (rs.start_line_id,rs.end_line_id,rs.current_line_id)
            FOR UPDATE OF rs
            """)
    List<Bounds> lockReferencing(UUID scriptId, UUID lineId);

    /** 줄을 지울 때 jsonb 배열의 결과와 받아쓴 글에서 그 줄만 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE reading_sessions
            SET line_results=COALESCE((SELECT jsonb_agg(e) FROM jsonb_array_elements(line_results) e
                                       WHERE e->>'line_id'<>CAST(:lineId AS text)), '[]'::jsonb),
                line_said=line_said-CAST(:lineId AS text)
            WHERE script_id=:scriptId
              AND (line_said->CAST(:lineId AS text) IS NOT NULL
                   OR line_results @> jsonb_build_array(jsonb_build_object('line_id',CAST(:lineId AS text))))
            """)
    int removeResults(UUID scriptId, UUID lineId);
}
