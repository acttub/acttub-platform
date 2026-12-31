package com.acttub.actingapi.coaching.coach;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code coach_notes} 를 읽고 쓰는 문장. 읽기는 대화 행({@code coach_conversations})을 조인해 회차로도 찾는다. */
interface CoachNoteJpaRepository extends Repository<CoachNoteEntity, UUID>, NotedPractices {

    @Override
    @Query("""
            select exists (select n.id from CoachNoteEntity n
                where n.conversationId in (select c.id from CoachConversationEntity c where c.practiceId = :practiceId))
            """)
    boolean noted(UUID practiceId);

    String COLUMNS = """
            select n.id, n.conversationId, n.format, n.kind, n.title,
                   n.summaryQuotes, n.nextTake, n.actorWords,
                   n.corrections, n.tags, n.fallback,
                   n.sourceRevision, n.legacyReport, n.createdAt,
                   n.lineNotes
            from CoachNoteEntity n
            join CoachConversationEntity c on c.id = n.conversationId
            """;

    /** 연습 화면이 싣는 노트 — 한 문장이다. */
    @Query(COLUMNS + " where c.practiceId = :practiceId")
    Optional<Stored> ofPractice(UUID practiceId);

    /** jsonb 칸은 저장된 글 그대로 온다(SQL NULL 은 {@code null}, JSON null 은 글자 {@code null}). */
    record Stored(UUID id, UUID conversationId, String format, String kind, String title, String summaryQuotes,
            String nextTake, String actorWords, String corrections, String tags, boolean fallback, int sourceRevision,
            String legacyReport, Instant createdAt, String lineNotes) { }

    /** 있으면 같은 줄(id·만든 시각은 그대로)을 새 내용으로 고치고 대사별 메모를 비운다. 없으면 만든다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into CoachNoteEntity (id, conversationId, format, kind, title, summaryQuotes, nextTake, actorWords,
                                         corrections, tags, fallback, sourceRevision, legacyReport, createdAt)
            values (:id, :conversationId, :format, :kind, :title, :summaryQuotes, :nextTake, :actorWords,
                    :corrections, :tags, :fallback, :sourceRevision, :legacyReport, :now)
            on conflict (conversationId) do update set
                format = excluded.format, kind = excluded.kind, title = excluded.title,
                summaryQuotes = excluded.summaryQuotes, nextTake = excluded.nextTake,
                actorWords = excluded.actorWords, corrections = excluded.corrections, tags = excluded.tags,
                fallback = excluded.fallback, sourceRevision = excluded.sourceRevision,
                legacyReport = excluded.legacyReport, lineNotes = '[]'
            """)
    int upsert(UUID id, UUID conversationId, String format, String kind, String title, String summaryQuotes,
            String nextTake, String actorWords, String corrections, String tags, boolean fallback, int sourceRevision,
            String legacyReport, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CoachNoteEntity n set n.lineNotes = :lineNotes where n.conversationId = :conversationId")
    int saveLineNotes(UUID conversationId, String lineNotes);

    /** 다른 묶음에서 최근 60일 안에 끝난 코칭의 새 노트를 최신 순으로 읽는다. */
    record PriorNote(Instant at, String situation, String title, String nextTake, String corrections, String rating) { }

    @NativeQuery("""
            SELECT c.closed_at AS at, p.situation, n.title, n.next_take, CAST(n.corrections AS text) AS corrections,
                   (SELECT r.rating FROM note_ratings r WHERE r.note_id=n.id ORDER BY r.created_at DESC LIMIT 1) AS rating
            FROM practices current
            JOIN practices p ON p.user_id=current.user_id AND p.root_id<>current.root_id
            JOIN coach_conversations c ON c.practice_id=p.id AND c.status='closed'
            JOIN coach_notes n ON n.conversation_id=c.id AND n.format='v2'
            WHERE current.id=:practiceId AND current.user_id=:userId
              AND c.closed_at > now() - interval '60 days'
              AND (n.title IS NOT NULL OR n.next_take IS NOT NULL)
            ORDER BY c.closed_at DESC
            LIMIT :limit
            """)
    List<PriorNote> priorNotes(UUID userId, UUID practiceId, int limit);

    /** V109에 회차의 배열로 옮긴 노트 중 가장 최근 것만 고른다. */
    record Legacy(UUID id, UUID conversationId, String reportType, String report, Long sourceRevision,
            Instant createdAt) { }

    String LATEST_PREVIOUS_NOTE = """
            SELECT CAST(e->'note'->>'id' AS uuid) AS id,CAST(e->>'id' AS uuid) AS conversation_id,
                   e->'note'->>'report_type' AS report_type,CAST(e->'note'->'report' AS text) AS report,
                   CAST(e->'note'->>'source_revision' AS bigint) AS source_revision,
                   CAST(e->'note'->>'created_at' AS timestamptz) AS created_at
            FROM jsonb_array_elements(p.previous_conversations) e
            WHERE jsonb_typeof(e->'note')='object'
            ORDER BY created_at DESC,id DESC
            LIMIT 1
            """;

    @NativeQuery("SELECT old.* FROM practices p CROSS JOIN LATERAL (" + LATEST_PREVIOUS_NOTE
            + ") old WHERE p.id=:practiceId AND p.user_id=:userId")
    Legacy legacy(UUID userId, UUID practiceId);

    record Take(UUID rootId, String answers, String nextTake, String report) { }

    /** 노트 단건 조회처럼 지금 대화의 노트가 없을 때만 앞선 대화의 마지막 노트를 쓴다. */
    @NativeQuery("""
            SELECT p.root_id, j.answers, n.next_take,
                   CASE WHEN n.id IS NULL THEN old.report ELSE CAST(n.legacy_report AS text) END AS report
            FROM practices p
            LEFT JOIN coach_conversations c ON c.practice_id=p.id
            LEFT JOIN coach_notes n ON n.conversation_id=c.id
            LEFT JOIN actor_journals j ON j.practice_id=p.id AND j.user_id=p.user_id
            LEFT JOIN LATERAL (
            """ + LATEST_PREVIOUS_NOTE + """
            ) old ON n.id IS NULL
            WHERE p.user_id=:userId AND p.root_id=ANY(:rootIds) AND p.legacy_hidden_at IS NULL
              AND (j.id IS NOT NULL OR n.id IS NOT NULL OR old.id IS NOT NULL)
            ORDER BY p.root_id,p.ordinal DESC
            """)
    List<Take> groupTakes(UUID userId, UUID[] rootIds);
}
