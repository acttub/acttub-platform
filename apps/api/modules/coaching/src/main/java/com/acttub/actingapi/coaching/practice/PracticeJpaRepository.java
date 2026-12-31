package com.acttub.actingapi.coaching.practice;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.coaching.practice.PracticeViews.PreviousConversation;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Tuple;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 회차·묶음과 지운 연습의 기록을 읽고 쓴다. 잠금과 변경은 호출자의 트랜잭션에 참여한다. */
interface PracticeJpaRepository extends Repository<PracticeEntity, UUID>, PracticeOwners, PracticesFromReading {

    /** 묶음의 첫 행을 가리키는 root_id는 모든 회차에 있다. */
    @Override
    default boolean owns(UUID userId, UUID practiceId) {
        return groupOf(userId, practiceId) != null;
    }

    @Override
    @Query("select p.rootId from PracticeEntity p where p.id = :practiceId and p.userId = :userId")
    UUID groupOf(UUID userId, UUID practiceId);

    @Override
    @Query("select p.id from PracticeEntity p where p.userId = :userId and p.readingSessionId = :readingSessionId")
    UUID practiceOf(UUID userId, UUID readingSessionId);

    @Override
    @Query("""
            select r.readingSessionId from PracticeEntity p join PracticeEntity r on r.id = p.rootId
            where p.id = :practiceId and p.userId = :userId and r.readingSessionId is not null
            """)
    UUID readingSessionOf(UUID userId, UUID practiceId);

    /** 같은 요청 id 로 이미 만든 회차. (user_id, request_id) 가 유일하다. */
    @Query("""
            select p.id, p.requestFingerprint
            from PracticeEntity p
            where p.userId = :userId and p.requestId = :requestId
            """)
    Optional<Requested> requested(UUID userId, UUID requestId);

    /** 영상 없이 시작한 대화 수. 리딩 녹음으로 시작한 것은 무료라 뺀다. */
    @Query("""
            select count(p) from PracticeEntity p
            where p.userId = :userId and p.videoId is null and p.readingSessionId is null and p.createdAt >= :since
            """)
    long countTalks(UUID userId, Instant since);

    @Query("""
            select p.rootId, p.videoId, p.faceMosaic
            from PracticeEntity p
            where p.id = :id and p.userId = :userId
            """)
    Optional<Source> source(UUID id, UUID userId);

    @Query("select coalesce(max(p.ordinal), 0) from PracticeEntity p where p.rootId = :rootId")
    int lastOrdinal(UUID rootId);

    /** 묶음의 첫 행을 잡는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p.id from PracticeEntity p where p.id = :rootId")
    Optional<UUID> lockGroup(UUID rootId);

    /** 이 사람의 묶음 첫 행을 잡는다. 첫 행이 아니면 빈 값이다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p.id from PracticeEntity p where p.id = :rootId and p.userId = :userId and p.rootId = :rootId")
    Optional<UUID> lockOwnGroup(UUID rootId, UUID userId);

    /** 이 사람의 회차를 잡고 단계를 읽는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p.stage from PracticeEntity p where p.id = :id and p.userId = :userId")
    Optional<String> lockStage(UUID id, UUID userId);

    @Query("select p.id from PracticeEntity p where p.rootId = :rootId and p.stage <> 'closed' order by p.ordinal")
    List<UUID> open(UUID rootId, Limit limit);

    @Query("select p.stage from PracticeEntity p where p.id = :id")
    String stage(UUID id);

    @Query("select p.closeReason from PracticeEntity p where p.id = :id")
    String closeReason(UUID id);

    /**
     * 회차 하나를 넣는다. 세션 목적을 보내지 않으면 첫 회차의 것을 이어받는다(리딩 녹음으로 시작한 묶음을 영상으로 이으면 평가 받기).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into PracticeEntity (id, userId, videoId, rootId, ordinal, stage, experienceVersion, requestId,
                                        requestFingerprint, situation, characterContext, goal, blockageKind, subBranch,
                                        blockageDetail, title, sessionPurpose, faceMosaic, videoPurgeAfter, language, createdAt,
                                        updatedAt)
            values (:id, :userId, :videoId, :rootId, :ordinal, :stage, :experienceVersion, :requestId, :fingerprint,
                    :situation, :characterContext, :goal, :blockageKind, :subBranch, :blockageNote, :title,
                    coalesce(:sessionPurpose,
                             (select case when r.sessionPurpose = 'reading' then 'evaluate' else r.sessionPurpose end
                              from PracticeEntity r where r.id = :rootId)),
                    coalesce(:faceMosaic, false), :videoPurgeAfter, :language, :now, :now)
            """)
    int insert(UUID id, UUID userId, UUID videoId, UUID rootId, int ordinal, String stage, String experienceVersion,
            UUID requestId, String fingerprint, String situation, String characterContext, String goal,
            String blockageKind, String subBranch, String blockageNote, String title, String sessionPurpose,
            Boolean faceMosaic, Instant videoPurgeAfter, String language, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update PracticeEntity p set p.readingSessionId = :readingSessionId where p.id = :id")
    int linkReading(UUID id, UUID readingSessionId);

    /** 영상을 지우기로 한 회차의 시한만 옮긴다. 고르지 않은 회차는 그대로다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update PracticeEntity p set p.videoPurgeAfter = :after where p.id = :id and p.videoPurgeAfter is not null")
    int rescheduleVideoPurge(UUID id, Instant after);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update PracticeEntity p set p.videoPurgeAfter = null where p.id = :id")
    int videoPurged(UUID id);

    /** 보낸 것만 바꾼다. 숨김은 처음 숨긴 시각을 지키고 풀면 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update PracticeEntity p
            set p.favorite = coalesce(:favorite, p.favorite),
                p.hiddenAt = case when :hidden is null then p.hiddenAt
                                  when :hidden = true then coalesce(p.hiddenAt, :now)
                                  else null end,
                p.title = coalesce(:title, p.title),
                p.updatedAt = :now
            where p.id = :rootId
            """)
    int updateGroup(UUID rootId, Boolean favorite, Boolean hidden, String title, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update PracticeEntity p set p.userId = :to where p.userId = :from")
    int reassign(UUID from, UUID to);

    record Requested(UUID id, String requestFingerprint) { }

    record Source(UUID rootId, UUID videoId, boolean faceMosaic) { }

    // 지운 연습의 영상과 무료 횟수 표시

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PracticeDeletionMarkEntity m where m.deletedAt < :cutoff")
    void forgetOldMarks(Instant cutoff);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PracticeDeletionMarkEntity m where m.userId = :userId")
    void forgetMarksOf(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from DeletedPracticeVideoEntity d where d.videoId = :videoId")
    void forgetRetainedVideo(UUID videoId);

    record RetainedVideo(UUID id, UUID userId, String objectKey, String posterKey, Instant purgedAt) { }

    String RETAINED_VIDEO = """
            SELECT d.video_id,d.user_id,v.object_key,v.poster_key,v.purged_at
            FROM deleted_practice_videos d JOIN videos v ON v.id=d.video_id
            """;

    /** 보관 문서의 현재 버전에 답하지 않은 사람도 보관하지 않는다. 영상과 보관 행은 한꺼번에 잠근다. */
    @NativeQuery(RETAINED_VIDEO + """
            WHERE d.deleted_at<:cutoff OR NOT EXISTS (
                SELECT 1
                FROM (SELECT id FROM consent_documents
                      WHERE type='retention' AND locale='ko'
                      ORDER BY published_at DESC,id DESC LIMIT 1) current_document
                JOIN LATERAL (SELECT action FROM user_consents
                              WHERE user_consents.user_id=d.user_id
                                AND user_consents.document_id=current_document.id
                              ORDER BY occurred_at DESC,id DESC LIMIT 1) last_decision ON true
                WHERE last_decision.action='granted')
            ORDER BY d.deleted_at,d.video_id LIMIT 500 FOR UPDATE OF d,v
            """)
    List<RetainedVideo> lockExpiredVideos(OffsetDateTime cutoff);

    @NativeQuery(RETAINED_VIDEO + "WHERE d.user_id=:userId ORDER BY d.video_id FOR UPDATE OF d,v")
    List<RetainedVideo> lockRetainedVideos(UUID userId);

    String JOB_COLUMNS = """
            j.id AS job_id,j.status AS job_status,j.failure_reason,j.attempt_count
            """;

    /**
     * 회차의 분석 작업 하나. <b>열린 것(pending·running)을 먼저</b> 고르고 없으면 마지막 것을 고른다. 화면이 보고 싶은 것은
     * "지금 도는 작업"이고, 재시도가 같은 시각에 걸리면 시각만으로는 새 작업과 옛 작업이 갈리지 않는다.
     */
    String LATEST_ANALYZE_JOB = """
            LEFT JOIN LATERAL (SELECT id,status,failure_reason,attempt_count
                               FROM ai_jobs
                               WHERE target_id=p.id AND kind='analyze'
                               ORDER BY (status IN ('pending','running')) DESC,created_at DESC,id DESC
                               LIMIT 1) j ON true
            """;

    /** 회차 한 줄을 만드는 SELECT — 상세·목록·응답이 모두 이 모양을 쓴다. */
    String PRACTICE_COLUMNS = """
            p.id,p.root_id,p.ordinal,p.video_id,p.stage,p.close_reason,p.experience_version,
                   p.situation,p.character_context,p.goal,p.blockage_kind,p.sub_branch,p.blockage_detail,p.session_purpose,
                   p.created_at,
                   CASE WHEN v.purged_at IS NULL THEN v.poster_key END AS poster_key,
                   NULLIF(v.duration_ms,0) AS video_duration_ms,
                   a.status AS analysis_status,
                   c.id AS conversation_id,c.status AS conversation_status,
                   (SELECT count(*) FROM coach_messages m WHERE m.conversation_id=c.id) AS conversation_count,
                   n.id AS note_id,n.title AS note_title,n.kind AS note_kind,
            """ + JOB_COLUMNS;

    String PRACTICE_JOINS = """
            LEFT JOIN videos v ON v.id=p.video_id
            LEFT JOIN analyses a ON a.practice_id=p.id
            LEFT JOIN coach_conversations c ON c.practice_id=p.id
            LEFT JOIN coach_notes n ON n.conversation_id=c.id
            """ + LATEST_ANALYZE_JOB;

    /** 묶음은 회차 행마다 묶음 속성(첫 행)과 묶음 전체의 집계를 함께 싣는다. */
    String GROUP_ROWS = "SELECT " + PRACTICE_COLUMNS + """
            ,root.title AS group_title,root.tags AS group_tags,root.favorite AS group_favorite,
                   root.hidden_at AS group_hidden_at,v.purged_at AS video_purged_at,
                   (SELECT max(gc.updated_at)
                    FROM coach_conversations gc
                    JOIN practices gp ON gp.id=gc.practice_id
                    WHERE gp.root_id=p.root_id) AS last_conversation_at,
                   (SELECT count(DISTINCT gp.id)
                    FROM practices gp
                    JOIN coach_conversations gc ON gc.practice_id=gp.id
                    JOIN coach_notes gn ON gn.conversation_id=gc.id
                    WHERE gp.root_id=p.root_id) AS practiced_count
            FROM practices p
            JOIN practices root ON root.id=p.root_id
            """ + PRACTICE_JOINS + """
            WHERE p.user_id=:userId
              AND p.legacy_hidden_at IS NULL
            """;

    /**
     * 무료 코칭 한도(SOMA-818)가 세는 오늘 회차 수. 보상형 광고 버튼(SOMA-1067)이 한도 소진을 볼 때도 같은 문장을 쓴다.
     * 리딩 녹음으로 시작한 코칭(SOMA-791)은 무료라 세지 않는다. 그 묶음을 영상으로 이은 회차는 센다.
     * 분석이 실패해 닫힌 회차는 코칭을 받지 못했으므로 세지 않는다. 다시 분석하면 그 회차가 다시 든다.
     * 지운 연습(SOMA-985)도 그날 쓴 횟수다 — 지우고 다시 하는 길로 한도가 풀리지 않는다. 그만둔 회차를 다시 분석한 것도 같은
     * 표시로 센다.
     */
    String FREE_COACHING_SESSIONS_SINCE = """
            SELECT (SELECT count(*) FROM practices
                    WHERE user_id=:userId AND created_at>=:since AND reading_session_id IS NULL
                      AND close_reason IS DISTINCT FROM 'analysis_failed')
                 + (SELECT count(*) FROM practice_deletion_marks
                    WHERE user_id=:userId AND practice_created_at>=:since AND NOT from_reading)
            """;

    @NativeQuery(FREE_COACHING_SESSIONS_SINCE)
    long sessionsSince(UUID userId, OffsetDateTime since);

    @NativeQuery("SELECT " + PRACTICE_COLUMNS + "FROM practices p\n" + PRACTICE_JOINS
            + "WHERE p.id=:practiceId AND p.user_id=:userId")
    List<Tuple> detail(UUID userId, UUID practiceId);

    @NativeQuery("SELECT p.stage,p.close_reason,a.status AS analysis_status," + JOB_COLUMNS
            + "FROM practices p\nLEFT JOIN analyses a ON a.practice_id=p.id\n" + LATEST_ANALYZE_JOB
            + "WHERE p.id=:practiceId AND p.user_id=:userId")
    List<Tuple> status(UUID userId, UUID practiceId);

    String VISIBLE = GROUP_ROWS + " AND root.hidden_at IS NULL ";
    String GROUP_ORDER = " ORDER BY root.created_at DESC,root.id DESC,p.ordinal";

    @NativeQuery(GROUP_ROWS + " AND (root.hidden_at IS NOT NULL)=:hidden" + GROUP_ORDER)
    List<Tuple> groups(UUID userId, boolean hidden);

    @NativeQuery(VISIBLE + " AND root.favorite=true" + GROUP_ORDER)
    List<Tuple> favorites(UUID userId);

    @NativeQuery(VISIBLE + " AND p.created_at>=:since" + GROUP_ORDER)
    List<Tuple> recent(UUID userId, OffsetDateTime since);

    @NativeQuery(GROUP_ROWS + " AND p.root_id=:rootId ORDER BY p.ordinal")
    List<Tuple> group(UUID userId, UUID rootId);

    record AnalysisRow(UUID id, String format, String status, String record) { }

    @NativeQuery("""
            SELECT a.id,a.format,a.status,CAST(a.record AS text) AS record
            FROM analyses a JOIN practices p ON p.id=a.practice_id
            WHERE p.id=:id AND p.user_id=:userId
            """)
    AnalysisRow analysis(UUID userId, UUID id);

    @NativeQuery("""
            SELECT p.id
            FROM ai_jobs j
            JOIN practices p ON p.id=j.target_id
            WHERE j.user_id=:userId
              AND j.request_id=:requestId
            """)
    List<UUID> retryJobs(UUID userId, UUID requestId);

    @NativeQuery("""
            SELECT to_char(a.at AT TIME ZONE 'Asia/Seoul','YYYY-MM-DD') AS day,
                   count(*) FILTER (WHERE a.kind='coaching') AS coaching,
                   count(*) FILTER (WHERE a.kind='reading') AS reading,
                   count(*) FILTER (WHERE a.kind='challenge') AS challenge
            FROM (
                -- 대화나 노트가 여럿이어도 회차 하나는 한 번이다.
                SELECT 'coaching' AS kind,p.created_at AS at
                FROM practices p
                WHERE p.user_id=:userId
                  AND (EXISTS (SELECT 1 FROM coach_conversations c
                               JOIN coach_notes n ON n.conversation_id=c.id
                               WHERE c.practice_id=p.id)
                       -- 옛 연습의 앞선 대화에만 노트가 있던 회차(V109).
                       OR EXISTS (SELECT 1 FROM jsonb_array_elements(p.previous_conversations) e
                                  WHERE jsonb_typeof(e->'note')='object'))
                UNION ALL
                SELECT 'reading',started_at FROM reading_sessions WHERE user_id=:userId AND status='completed'
                UNION ALL
                SELECT 'challenge',created_at FROM challenge_entries WHERE user_id=:userId
            ) a
            GROUP BY day
            ORDER BY day
            """)
    List<Tuple> practiceDays(UUID userId);

    /** 영상이 지금 속한 계정은 이관이나 연습 삭제로 회차를 만든 사람과 달라질 수 있다. */
    record VideoPurge(UUID practiceId, UUID videoId, UUID ownerId) { }

    @NativeQuery("""
            SELECT p.id AS practice_id,v.id AS video_id,v.user_id
            FROM practices p
            JOIN videos v ON v.id=p.video_id
            WHERE p.video_purge_after IS NOT NULL
              AND (p.video_purge_after<=:now OR (p.stage='closed' AND p.close_reason='conversation_closed'))
              AND NOT EXISTS(SELECT 1 FROM practices o
                             WHERE o.video_id=p.video_id AND o.id<>p.id AND o.stage<>'closed'
                               AND (o.video_purge_after IS NULL OR o.video_purge_after>:now))
              AND NOT EXISTS(SELECT 1 FROM challenge_entries e
                             WHERE e.video_id=p.video_id AND e.visibility='public')
            ORDER BY p.video_purge_after
            LIMIT 100
            """)
    List<VideoPurge> dueVideoPurges(OffsetDateTime now);

    @NativeQuery("""
            SELECT id FROM videos
            WHERE id=:videoId AND user_id=:userId AND purged_at IS NULL
            FOR UPDATE
            """)
    UUID lockUsableVideo(UUID userId, UUID videoId);

    /** 옛 연습에서 가장 최근 대화를 빼고 남은 앞선 대화다. 새로 대답하거나 이어 갈 수 없다. */
    @NativeQuery("""
            SELECT CAST(e->>'id' AS uuid) AS id,'closed' AS status,CAST(e->>'created_at' AS timestamptz) AS created_at
            FROM practices p
            CROSS JOIN LATERAL jsonb_array_elements(p.previous_conversations) e
            WHERE p.id=:practiceId
              AND p.user_id=:userId
            ORDER BY created_at DESC,id DESC
            """)
    List<PreviousConversation> previous(UUID userId, UUID practiceId);

    // 묶음을 지울 때 영상 다음으로 회차를 잠근다. 지운 뒤에도 무료 한도는 남는다.
    record DeletionRow(UUID id, Instant createdAt, UUID readingSessionId, String closeReason) { }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select p.id, p.createdAt, p.readingSessionId, p.closeReason
            from PracticeEntity p
            where p.rootId = :rootId and p.userId = :userId
            order by p.ordinal
            """)
    List<DeletionRow> lockForDeletion(UUID rootId, UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into PracticeDeletionMarkEntity (id, userId, practiceCreatedAt, fromReading, deletedAt)
            values (:id, :userId, :createdAt, :fromReading, :now)
            """)
    void markUse(UUID id, UUID userId, Instant createdAt, boolean fromReading, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into DeletedPracticeVideoEntity (videoId, userId, deletedAt)
            values (:videoId, :userId, :now)
            on conflict (videoId) do nothing
            """)
    void retainVideo(UUID videoId, UUID userId, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update PracticeEntity p
            set p.userId = :keeper, p.favorite = false, p.updatedAt = :now
            where p.rootId = :rootId and p.userId = :userId
            """)
    void handOverGroup(UUID rootId, UUID userId, UUID keeper, Instant now);

    @NativeQuery("""
            SELECT 1 AS used WHERE EXISTS(SELECT 1 FROM practices
                                          WHERE video_id=:videoId AND user_id=:userId AND root_id<>:rootId)
               OR EXISTS(SELECT 1 FROM challenge_entries WHERE video_id=:videoId)
            """)
    Integer usedOutsideGroup(UUID videoId, UUID userId, UUID rootId);
}
