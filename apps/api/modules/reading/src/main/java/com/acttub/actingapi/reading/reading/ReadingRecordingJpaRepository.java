package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.TranscriptSource;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code reading_recordings} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). */
interface ReadingRecordingJpaRepository extends Repository<ReadingRecordingEntity, UUID> {

    /** 응답에 싣는 녹음의 칸과 객체 키. */
    record Row(UUID id, UUID lineId, int attemptNo, int durationMs, String contentType, long byteSize, String transcript,
            TranscriptSource transcriptSource, Boolean matched, String objectKey) {
    }

    String ROW = """
            select new com.acttub.actingapi.reading.reading.ReadingRecordingJpaRepository$Row(
                   r.id, r.lineId, r.attemptNo, r.durationMs, r.contentType, r.byteSize,
                   r.transcript, r.transcriptSource, r.matched, r.objectKey)
            from ReadingRecordingEntity r
            """;

    @Query(ROW + "where r.id = :id")
    Optional<Row> row(UUID id);

    @Query(ROW + "where r.userId = :userId and r.requestId = :requestId")
    Optional<Row> byRequest(UUID userId, UUID requestId);

    @Query(ROW + "where r.readingSessionId = :sessionId and r.lineId = :lineId")
    Optional<Row> byLine(UUID sessionId, UUID lineId);

    /** 같은 줄의 올리기가 겹치면 여기서 줄을 선다. 방언 덕에 {@code for update} 로 나간다(§5-2). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(ROW + "where r.readingSessionId = :sessionId and r.lineId = :lineId")
    Optional<Row> lockByLine(UUID sessionId, UUID lineId);

    /** 그 회차의 녹음, 줄 순서. */
    @Query(ROW + "join ScriptLineEntity l on l.id = r.lineId where r.readingSessionId = :sessionId order by l.ordinal")
    List<Row> ofSession(UUID sessionId);

    /** 그 회차에서 녹음한 줄 수. */
    record Recorded(UUID sessionId, long lineCount) {
    }

    /** 그 대본의 회차마다 녹음한 줄 수. 녹음이 없는 회차는 없다. */
    @Query("""
            select new com.acttub.actingapi.reading.reading.ReadingRecordingJpaRepository$Recorded(
                   r.readingSessionId, count(distinct r.lineId))
            from ReadingRecordingEntity r join ReadingSessionEntity rs on rs.id = r.readingSessionId
            where rs.scriptId = :scriptId
            group by r.readingSessionId
            """)
    List<Recorded> recordedLines(UUID scriptId);

    /** 지울 녹음의 id 와 객체 키. */
    record Stored(UUID id, String objectKey) {
    }

    /**
     * 그 회차의 녹음을 잠가 읽는다. 다른 트랜잭션이 지우는 중인 행은 그 커밋을 기다렸다가 빠진다. 회차 행을 먼저 잡고 부르면
     * 새 녹음이 들어오지 못해(녹음의 FK 가 회차 행의 잠금 뒤에서 기다린다) 읽은 행이 지울 행의 전부다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select new com.acttub.actingapi.reading.reading.ReadingRecordingJpaRepository$Stored(r.id, r.objectKey)
            from ReadingRecordingEntity r where r.readingSessionId = :sessionId
            """)
    List<Stored> lockOfSession(UUID sessionId);

    /**
     * 그 줄의 녹음을 잠가 읽는다. 줄 행을 먼저 잡고 부르면 새 녹음이 들어오지 못해(녹음의 FK 가 줄 행의 잠금 뒤에서 기다린다)
     * 읽은 행이 지울 행의 전부다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select new com.acttub.actingapi.reading.reading.ReadingRecordingJpaRepository$Stored(r.id, r.objectKey)
            from ReadingRecordingEntity r where r.lineId = :lineId
            """)
    List<Stored> lockOfLine(UUID lineId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ReadingRecordingEntity r where r.id in :ids")
    int deleteAll(Collection<UUID> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r.objectKey from ReadingRecordingEntity r where r.id = :id and r.userId = :userId")
    Optional<String> lockObjectKey(UUID id, UUID userId);

    @Query("select coalesce(sum(r.byteSize), 0) from ReadingRecordingEntity r where r.userId = :userId")
    long storedBytes(UUID userId);

    /** 그 키를 이 회차의 행이나 회차 연결이 빈 보관 행이 가리키는가. */
    @Query("""
            select r.id from ReadingRecordingEntity r
            where (r.readingSessionId = :sessionId or r.readingSessionId is null) and r.objectKey = :objectKey
            """)
    List<UUID> pointingAt(UUID sessionId, String objectKey, Limit limit);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ReadingRecordingEntity (id, userId, readingSessionId, lineId, requestId, attemptNo, objectKey, contentType,
                                                byteSize, durationMs, transcript, transcriptSource, matched, createdAt, updatedAt)
            values (:id, :userId, :sessionId, :lineId, :requestId, :attemptNo, :objectKey, :contentType,
                    :byteSize, :durationMs, :transcript, :transcriptSource, :matched, :now, :now)
            """)
    int insert(UUID id, UUID userId, UUID sessionId, UUID lineId, UUID requestId, int attemptNo, String objectKey,
            String contentType, long byteSize, int durationMs, String transcript, TranscriptSource transcriptSource,
            Boolean matched, Instant now);

    /** 같은 줄의 다시 말하기 — 행은 하나이고 요청·시도 번호·객체·전사를 바꾼다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingRecordingEntity r
            set r.requestId = :requestId, r.attemptNo = :attemptNo, r.objectKey = :objectKey, r.contentType = :contentType,
                r.byteSize = :byteSize, r.durationMs = :durationMs, r.transcript = :transcript,
                r.transcriptSource = :transcriptSource, r.matched = :matched, r.updatedAt = :now
            where r.id = :id
            """)
    int replace(UUID id, UUID requestId, int attemptNo, String objectKey, String contentType, long byteSize, int durationMs,
            String transcript, TranscriptSource transcriptSource, Boolean matched, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ReadingRecordingEntity r where r.id = :id")
    int delete(UUID id);

    /** 녹음한 줄과 그 줄을 말할 때의 글. */
    record LineSource(UUID recordingId, int lineNo, UUID lineId, String text, String transcript, String objectKey,
            String contentType, Integer durationMs) {
    }

    /** 그 회차의 녹음, 대본 순서. 글은 읽는 글(speech)이 있으면 말 표시(⟦ko⟧ 같은)를 빈칸으로 바꾼 것이고 없으면 원문이다. */
    @Query("""
            select new com.acttub.actingapi.reading.reading.ReadingRecordingJpaRepository$LineSource(
                   r.id, l.ordinal, l.id, coalesce(cast(regexp_replace(l.speech, '⟦[a-z][a-z]⟧', ' ', 'g') as String), l.text),
                   r.transcript, r.objectKey, r.contentType, r.durationMs)
            from ReadingRecordingEntity r join ScriptLineEntity l on l.id = r.lineId
            where r.readingSessionId = :sessionId
            order by l.ordinal
            """)
    List<LineSource> spokenLines(UUID sessionId);

    /**
     * 그 녹음을 저장할 때 대조한 원문과 같은 글 — 회차 연습 구간 안의 내 대사 줄(내 배역이 든 함께 말하는 줄 포함)이 아니면
     * 비어 있다. native 의 {@code = ANY(배열 칸)} 은 HQL 에 없어 {@code array_contains}({@code @>})로 쓴다.
     */
    @Query("""
            select coalesce(regexp_replace(l.speech, '⟦[a-z][a-z]⟧', ' ', 'g'), l.text)
            from ReadingRecordingEntity r
            join ReadingSessionEntity rs on rs.id = r.readingSessionId
            join ScriptLineEntity s on s.id = rs.startLineId
            join ScriptLineEntity e on e.id = rs.endLineId
            join ScriptLineEntity l on l.id = r.lineId and l.scriptId = rs.scriptId
            where r.id = :id
              and l.kind = com.acttub.actingapi.platform.schema.ScriptLineKind.DIALOGUE
              and l.ordinal between s.ordinal and e.ordinal
              and (array_contains(rs.myCharacterIds, l.characterId)
                   or exists (select 1 from ScriptCharacterEntity lc
                              where lc.id = l.characterId and array_overlaps(lc.memberIds, rs.myCharacterIds)))
            """)
    List<String> myLineText(UUID id);

    record TranscriptionTarget(Integer durationMs, Boolean current) {
    }

    /** 모델 호출 직전과 결과를 적을 때 모두 같은 문장에서 계정 상태를 확인한다. */
    @NativeQuery("""
            SELECT r.duration_ms,
                   (r.object_key=:key AND r.transcript_source='stt' AND (r.transcript IS NULL OR btrim(r.transcript)='')
                    AND u.status='active') AS current
            FROM reading_recordings r JOIN users u ON u.id=r.user_id
            WHERE r.id=:id
            """)
    TranscriptionTarget transcriptionTarget(UUID id, String key);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE reading_recordings r
            SET transcript=:transcript, matched=CAST(:matched AS boolean), updated_at=CAST(:now AS timestamptz)
            WHERE r.id=:id AND r.object_key=:key AND r.transcript_source='stt'
              AND (r.transcript IS NULL OR btrim(r.transcript)='')
              AND EXISTS (SELECT 1 FROM users u WHERE u.id=r.user_id AND u.status='active')
            """)
    int fill(UUID id, String key, String transcript, Boolean matched, Instant now);

    @NativeQuery("""
            WITH removed AS (
                DELETE FROM reading_recordings r
                USING reading_sessions rs
                WHERE rs.id=r.reading_session_id
                  AND rs.script_id=:scriptId
                RETURNING r.object_key
            )
            SELECT object_key FROM removed
            """)
    List<String> deleteOfScript(UUID scriptId);

    /** 각 줄의 마지막 녹음 하나만 읽는다. DISTINCT ON은 PostgreSQL 전용이다. */
    @NativeQuery("""
            SELECT DISTINCT ON (line_id) line_id,object_key,content_type,duration_ms,byte_size,
                   transcript,transcript_source
            FROM reading_recordings
            WHERE reading_session_id=:readingSessionId AND user_id=:userId AND line_id IS NOT NULL
            ORDER BY line_id,attempt_no DESC,created_at DESC
            """)
    List<ReadingVoiceMaterial.Recording> latestOfSession(UUID readingSessionId, UUID userId);
}
