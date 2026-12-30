package com.acttub.actingapi.coaching.practice.adapter.db;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountRowLock;
import com.acttub.actingapi.coaching.practice.app.PracticeRepository;
import com.acttub.actingapi.coaching.practice.app.PracticeStageTransitions;
import com.acttub.actingapi.coaching.practice.app.PracticeViews.GroupView;
import com.acttub.actingapi.coaching.practice.app.PracticeViews.JobView;
import com.acttub.actingapi.coaching.practice.app.PracticeViews.PracticeDayView;
import com.acttub.actingapi.coaching.practice.app.PracticeViews.PracticeView;
import com.acttub.actingapi.coaching.practice.app.PracticeViews.StatusView;
import com.acttub.actingapi.coaching.practice.app.PracticeViews.AnalysisView;
import com.acttub.actingapi.coaching.practice.domain.ObservationPack;
import com.acttub.actingapi.coaching.practice.domain.PracticeRules;
import com.acttub.actingapi.integration.observation.VideoRecord;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.JacksonException;
import com.acttub.actingapi.platform.ledger.AiJobLedger;
import com.acttub.actingapi.platform.persistence.NativeTuples;
import com.acttub.actingapi.platform.schema.AiJobKind;
import com.acttub.actingapi.platform.web.OutputLanguage;
import jakarta.persistence.EntityManager;
import org.springframework.data.domain.Limit;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 0.1.0 회차·묶음과 분석 작업의 저장소.
 *
 * <p><b>잠그는 순서가 규칙을 세운다.</b> 회차를 만드는 넷(시작·말로 시작·이어하기·재시도)은 첫 문장으로 <b>사용자 행</b>을 잡는다.
 * 연습 삭제·이관·탈퇴·영상 삭제와 파기도 그 행부터 잡으므로 한 사람의 쓰기가 거기서 줄을 서고, 하루 한도도 그 안에서 센다. 그다음
 * 이어하기·재시도는 <b>묶음의 첫 행</b>(서로 다른 요청 id 로 겹쳐 온 이어하기 가운데 하나만 차수를 받는다), 영상을 쓰는 것은
 * <b>영상 행</b>(참여작 공개·포스터 붙이기와 줄을 선다)을 잡는다(apps/api/CONTRACT.md §5-2).
 *
 * <p>회차와 작업은 한 트랜잭션이다 — 도중에 실패하면 둘 다 없다.
 *
 * <p>{@code practices} 한 표만 쓰는 문장은 {@link PracticeJpaRepository} 의 JPQL·HQL 이다. 회차를 화면에 싣는 조회와 다른 기능의
 * 표(videos·analyses·coach_*·ai_jobs·users·reading_sessions·challenge_entries)를 함께 보거나 쓰는
 * 문장은 native 로 남았다(apps/api/CONTRACT.md §5-9,
 * {@code native-sql-files.txt} 의 남김 줄).
 */
@Repository
class PostgresPracticeRepository implements PracticeRepository {
    private static final String ANALYZE = AiJobKind.ANALYZE.dbValue();

    private static final String JOB_COLUMNS = """
            j.id AS job_id,j.status AS job_status,j.failure_reason,j.attempt_count
            """;

    /**
     * 회차의 분석 작업 하나. <b>열린 것(pending·running)을 먼저</b> 고르고 없으면 마지막 것을 고른다. 화면이 보고 싶은 것은
     * "지금 도는 작업"이고, 재시도가 같은 시각에 걸리면 시각만으로는 새 작업과 옛 작업이 갈리지 않는다.
     */
    private static final String LATEST_ANALYZE_JOB = """
            LEFT JOIN LATERAL (SELECT id,status,failure_reason,attempt_count
                               FROM ai_jobs
                               WHERE target_id=p.id AND kind='analyze'
                               ORDER BY (status IN ('pending','running')) DESC,created_at DESC,id DESC
                               LIMIT 1) j ON true
            """;

    /** 회차 한 줄을 만드는 SELECT — 상세·목록·응답이 모두 이 모양을 쓴다. */
    private static final String PRACTICE_COLUMNS = """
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

    private static final String PRACTICE_JOINS = """
            LEFT JOIN videos v ON v.id=p.video_id
            LEFT JOIN analyses a ON a.practice_id=p.id
            LEFT JOIN coach_conversations c ON c.practice_id=p.id
            LEFT JOIN coach_notes n ON n.conversation_id=c.id
            """ + LATEST_ANALYZE_JOB;

    /** 묶음은 회차 행마다 묶음 속성(첫 행)과 묶음 전체의 집계를 함께 싣는다. */
    private static final String GROUP_ROWS = "SELECT " + PRACTICE_COLUMNS + """
            ,root.title AS group_title,root.tags AS group_tags,root.favorite AS group_favorite,
                   root.hidden_at AS group_hidden_at,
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
     * 지운 연습(SOMA-985)도 그날 쓴 횟수다 — 지우고 다시 하는 길로 한도가 풀리지 않는다. 그만둔 회차를 다시 분석한 것도 같은
     * 표시로 센다({@link #retryAnalysis}).
     */
    static final String FREE_COACHING_SESSIONS_SINCE = """
            SELECT (SELECT count(*) FROM practices
                    WHERE user_id=:userId AND created_at>=:since AND reading_session_id IS NULL)
                 + (SELECT count(*) FROM practice_deletion_marks
                    WHERE user_id=:userId AND practice_created_at>=:since AND NOT from_reading)
            """;

    private final PracticeJpaRepository practices;
    private final EntityManager entityManager;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final AiJobLedger jobs;
    private final PracticeStageTransitions stages;

    private final AccountRowLock accountRows;

    PostgresPracticeRepository(PracticeJpaRepository practices, EntityManager entityManager,
                               PlatformTransactionManager transactionManager, ObjectMapper mapper,
                               AiJobLedger jobs,
                               PracticeStageTransitions stages,
                               AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.stages = stages;
        this.practices = practices;
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
        this.mapper = mapper;
        this.jobs = jobs;
    }

    @Override
    public AnalysisView analysis(UUID userId, UUID practiceId) {
        List<Tuple> rows = NativeTuples.list(entityManager.createNativeQuery("""
                SELECT a.id,a.format,a.status,CAST(a.record AS text) AS record
                FROM analyses a JOIN practices p ON p.id=a.practice_id
                WHERE p.id=:id AND p.user_id=:userId
                """, Tuple.class).setParameter("id", practiceId).setParameter("userId", userId));
        if (rows.isEmpty()) {
            return null;
        }
        Tuple row = rows.getFirst();
        try {
            var record = mapper.readTree(row.get("record", String.class));
            UUID id = row.get("id", UUID.class);
            boolean structured = VideoRecord.isRecord(record);
            return new AnalysisView(id, row.get("format", String.class), row.get("status", String.class),
                    structured ? null : new ObservationPack(id,
                            PracticeAnalysisMapper.observations(record.path("observations")),
                            PracticeAnalysisMapper.uncertainties(record.path("uncertainties"))),
                    structured ? PracticeAnalysisMapper.recordSummary(record) : null);
        } catch (JacksonException failure) {
            throw new IllegalStateException("practice analysis contains invalid JSON", failure);
        }
    }

    @Override
    public Started start(UUID userId, NewPractice practice, Quota quota, Instant now) {
        return transaction.execute(tx -> {
            lockOwner(userId);
            Started replayed = replay(userId, practice);
            if (replayed != null) {
                return replayed;
            }
            if (!lockUsableVideo(userId, practice.videoId())) {
                return new Started(StartOutcome.VIDEO_NOT_READY, null);
            }
            if (overQuota(userId, quota)) {
                return new Started(StartOutcome.QUOTA, null);
            }
            UUID id = UUID.randomUUID();
            insertPractice(id, id, 1, userId, practice, now);
            jobs.enqueue(userId, ANALYZE, id, practice.requestId(), practice.fingerprint(), now);
            return new Started(StartOutcome.CREATED, find(userId, id));
        });
    }

    @Override
    public Started startWithoutVideo(UUID userId, NewPractice practice, Quota quota, Instant now) {
        return transaction.execute(tx -> {
            lockOwner(userId);
            Started replayed = replay(userId, practice);
            if (replayed != null) {
                return replayed;
            }
            if (overQuota(userId, quota)) {
                return new Started(StartOutcome.QUOTA, null);
            }
            UUID id = UUID.randomUUID();
            insertPractice(id, id, 1, userId, practice, now, "conversing");
            return new Started(StartOutcome.CREATED, find(userId, id));
        });
    }

    @Override
    public Started startFromReading(UUID userId, NewPractice practice, UUID readingSessionId, Instant now) {
        return transaction.execute(tx -> {
            lockOwner(userId);
            Started replayed = replay(userId, practice);
            if (replayed != null) {
                return replayed;
            }
            // 리딩 회차 하나에 이 코칭은 하나다 — 이미 있으면(다른 요청 id 로 다시 눌렀어도) 그 회차를 돌려준다.
            UUID existing = existingFromReading(userId, readingSessionId);
            if (existing != null) {
                return new Started(StartOutcome.REPLAYED, find(userId, existing));
            }
            UUID id = UUID.randomUUID();
            insertPractice(id, id, 1, userId, practice, now, "conversing");
            practices.linkReading(id, readingSessionId);
            return new Started(StartOutcome.CREATED, find(userId, id));
        });
    }

    @Override
    public UUID existingFromReading(UUID userId, UUID readingSessionId) {
        List<UUID> rows = practices.fromReading(userId, readingSessionId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    @Override
    public Started continueGroup(UUID userId, UUID from, UUID videoId, NewPractice practice, Quota quota, Instant now) {
        return transaction.execute(tx -> {
            lockOwner(userId);
            Started replayed = replay(userId, practice);
            if (replayed != null) {
                return replayed;
            }
            PracticeJpaRepository.Source source = practices.source(from, userId).orElse(null);
            if (source == null) {
                return new Started(StartOutcome.NOT_FOUND, null);
            }
            UUID rootId = source.getRootId();
            lockGroup(rootId);
            if (openPracticeOf(rootId) != null) {
                return new Started(StartOutcome.IN_PROGRESS, null);
            }
            UUID video = videoId == null ? source.getVideoId() : videoId;
            if (!lockUsableVideo(userId, video)) {
                return new Started(StartOutcome.VIDEO_NOT_READY, null);
            }
            if (overQuota(userId, quota)) {
                return new Started(StartOutcome.QUOTA, null);
            }
            UUID id = UUID.randomUUID();
            int ordinal = 1 + practices.lastOrdinal(rootId);
            insertPractice(id, rootId, ordinal, userId,
                    new NewPractice(practice.requestId(), practice.fingerprint(), video, practice.experienceVersion(),
                            practice.situation(), practice.characterContext(), practice.goal(),
                            practice.blockageKind(), practice.subBranch(), practice.blockageNote(), null, null,
                            // 얼굴 가리기를 보내지 않았으면 이어받을 회차의 값을 쓴다.
                            practice.faceMosaic() != null ? practice.faceMosaic() : source.getFaceMosaic(),
                            practice.videoPurgeAfter()),
                    now);
            jobs.enqueue(userId, ANALYZE, id, practice.requestId(), practice.fingerprint(), now);
            return new Started(StartOutcome.CREATED, find(userId, id));
        });
    }

    @Override
    public Started retryAnalysis(
            UUID userId, UUID practiceId, UUID requestId, String fingerprint, Quota quota, Instant now) {
        return transaction.execute(tx -> {
            lockOwner(userId);
            List<Tuple> existing = NativeTuples.list(entityManager.createNativeQuery("""
                    SELECT p.id
                    FROM ai_jobs j
                    JOIN practices p ON p.id=j.target_id
                    WHERE j.user_id=:userId
                      AND j.request_id=:requestId
                    """, Tuple.class)
                    .setParameter("userId", userId)
                    .setParameter("requestId", requestId));
            if (!existing.isEmpty()) {
                return new Started(StartOutcome.REPLAYED, find(userId, existing.getFirst().get("id", UUID.class)));
            }
            PracticeJpaRepository.Source source = practices.source(practiceId, userId).orElse(null);
            if (source == null) {
                return new Started(StartOutcome.NOT_FOUND, null);
            }
            UUID rootId = source.getRootId();
            lockGroup(rootId);
            String closeReason = closeReason(practiceId);
            if (!"closed".equals(currentStage(practiceId)) || "conversation_closed".equals(closeReason)) {
                // 다시 분석하는 것은 분석이 닫은 회차(analysis_failed)와 그만둔 회차(cancelled)뿐이다. 대화까지 끝난 회차를
                // analyzing 으로 되돌리면 닫힌 대화가 붙은 채 분석을 다시 돈다(practice.start).
                return new Started(StartOutcome.NOT_FAILED, null);
            }
            UUID open = openPracticeOf(rootId);
            if (open != null) {
                return new Started(StartOutcome.IN_PROGRESS, null);
            }
            // 영상을 지우기로 한 회차는 실패한 뒤 하루가 지나면 영상이 없다. 분석할 것이 없으니 다시 걸지 않는다.
            if (!lockUsableVideo(userId, source.getVideoId())) {
                return new Started(StartOutcome.VIDEO_NOT_READY, null);
            }
            // 무료 코칭 한도는 사용자가 그만두고 다시 하는 것만 센다. 우리 쪽 실패로 닫힌 회차는 이미 센 그 회차다.
            boolean gaveUp = "cancelled".equals(closeReason);
            if ((gaveUp || quota == null || quota.kind() != Quota.Kind.SESSIONS) && overQuota(userId, quota)) {
                return new Started(StartOutcome.QUOTA, null);
            }
            if (gaveUp) {
                markUse(userId, now);
            }
            stages.retried(practiceId, now);
            practices.rescheduleVideoPurge(practiceId, now.plus(PracticeRules.VIDEO_PURGE_GRACE));
            jobs.enqueue(userId, ANALYZE, practiceId, requestId, fingerprint, now);
            return new Started(StartOutcome.CREATED, find(userId, practiceId));
        });
    }

    @Override
    public PracticeView find(UUID userId, UUID practiceId) {
        List<Tuple> rows = NativeTuples.list(entityManager.createNativeQuery(
                "SELECT " + PRACTICE_COLUMNS + "FROM practices p\n" + PRACTICE_JOINS
                        + "WHERE p.id=:practiceId AND p.user_id=:userId", Tuple.class)
                .setParameter("practiceId", practiceId)
                .setParameter("userId", userId));
        return rows.isEmpty() ? null : view(rows.getFirst());
    }

    @Override
    public StatusView status(UUID userId, UUID practiceId) {
        // 분석을 기다리는 화면이 몇 초마다 부른다 — 영상·대화·노트는 읽지 않는다.
        List<Tuple> rows = NativeTuples.list(entityManager.createNativeQuery(
                "SELECT p.stage,p.close_reason,a.status AS analysis_status," + JOB_COLUMNS
                        + "FROM practices p\nLEFT JOIN analyses a ON a.practice_id=p.id\n" + LATEST_ANALYZE_JOB
                        + "WHERE p.id=:practiceId AND p.user_id=:userId", Tuple.class)
                .setParameter("practiceId", practiceId)
                .setParameter("userId", userId));
        if (rows.isEmpty()) {
            return null;
        }
        Tuple row = rows.getFirst();
        return new StatusView(row.get("stage", String.class), row.get("close_reason", String.class),
                row.get("analysis_status", String.class), jobOf(row));
    }

    @Override
    public List<PracticeDayView> practiceDays(UUID userId) {
        var query = entityManager.createNativeQuery("""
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
                """, Tuple.class).setParameter("userId", userId);
        return NativeTuples.list(query).stream()
                .map(row -> new PracticeDayView(LocalDate.parse(row.get("day", String.class)), count(row, "coaching"),
                        count(row, "reading"), count(row, "challenge")))
                .toList();
    }

    private static int count(Tuple row, String column) {
        return row.get(column, Number.class).intValue();
    }

    @Override
    public List<GroupView> groups(UUID userId, String filter, Instant now) {
        StringBuilder sql = new StringBuilder(GROUP_ROWS).append("  AND root.hidden_at IS NULL\n");
        if ("favorite".equals(filter)) {
            sql.append("  AND root.favorite=true\n");
        }
        if ("recent30".equals(filter)) {
            sql.append("  AND p.created_at>=:since\n");
        }
        sql.append("ORDER BY root.created_at DESC,root.id DESC,p.ordinal");
        var query = entityManager.createNativeQuery(sql.toString(), Tuple.class).setParameter("userId", userId);
        if ("recent30".equals(filter)) {
            query.setParameter("since", now.minus(java.time.Duration.ofDays(30)).atOffset(ZoneOffset.UTC));
        }
        Map<UUID, List<Tuple>> byRoot = new LinkedHashMap<>();
        for (Tuple row : NativeTuples.list(query)) {
            byRoot.computeIfAbsent(row.get("root_id", UUID.class), key -> new ArrayList<>()).add(row);
        }
        return byRoot.values().stream().map(PostgresPracticeRepository::groupView).toList();
    }

    @Override
    public GroupView group(UUID userId, UUID rootId) {
        List<Tuple> rows = NativeTuples.list(entityManager.createNativeQuery(
                GROUP_ROWS + "  AND p.root_id=:rootId\nORDER BY p.ordinal", Tuple.class)
                .setParameter("userId", userId)
                .setParameter("rootId", rootId));
        return rows.isEmpty() ? null : groupView(rows);
    }

    @Override
    public Cancelled cancel(UUID userId, UUID practiceId, Instant now) {
        return transaction.execute(tx -> {
            if (practices.lockStage(practiceId, userId).isEmpty()) {
                return new Cancelled(CancelOutcome.NOT_FOUND, null);
            }
            // lease 를 지운다 — 돌고 있던 워커의 늦은 완료와 재큐가 받아들여지지 않는다(CONTRACT §5-7).
            int closed = jobs.cancel(ANALYZE, practiceId, now);
            if (closed == 0) {
                return new Cancelled(CancelOutcome.ALREADY_DONE, null);
            }
            stages.cancelled(practiceId, now);
            return new Cancelled(CancelOutcome.CANCELLED, status(userId, practiceId));
        });
    }

    @Override
    public GroupView updateGroup(
            UUID userId, UUID rootId, Boolean favorite, Boolean hidden, String title, Instant now) {
        return transaction.execute(tx -> {
            if (practices.lockOwnGroup(rootId, userId).isEmpty()) {
                return null;
            }
            practices.updateGroup(rootId, favorite, hidden, title, now);
            return group(userId, rootId);
        });
    }

    @Override
    public List<VideoPurge> dueVideoPurges(Instant now) {
        return NativeTuples.list(entityManager.createNativeQuery("""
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
                """, Tuple.class)
                .setParameter("now", now.atOffset(ZoneOffset.UTC))).stream()
                .map(row -> new VideoPurge(row.get("practice_id", UUID.class), row.get("user_id", UUID.class),
                        row.get("video_id", UUID.class)))
                .toList();
    }

    @Override
    public void videoPurged(UUID practiceId) {
        transaction.executeWithoutResult(tx -> practices.videoPurged(practiceId));
    }

    /**
     * 묶음 하나의 회차 행들({@link #GROUP_ROWS})로 묶음을 짓는다. 진행 중 회차는 닫히지 않은 첫 회차다. {@code practiced_count} 는
     * 노트가 생긴 회차 수로, 필터가 회차를 걸러도 묶음 전체를 센다(SOMA-810).
     */
    private static GroupView groupView(List<Tuple> rows) {
        Tuple first = rows.getFirst();
        List<PracticeView> practices = rows.stream().map(PostgresPracticeRepository::view).toList();
        return new GroupView(
                first.get("root_id", UUID.class),
                first.get("group_title", String.class),
                practices.size(),
                first.get("last_conversation_at", Instant.class),
                tags(first.get("group_tags", String.class)),
                first.get("group_favorite", Boolean.class),
                first.get("group_hidden_at", Instant.class),
                practices.stream().filter(p -> !"closed".equals(p.stage())).map(PracticeView::id).findFirst().orElse(null),
                practices,
                ((Number) first.get("practiced_count")).intValue());
    }

    /** 같은 요청 id 가 이미 만든 회차. 지문이 다르면 {@link StartOutcome#FINGERPRINT_MISMATCH}. */
    private Started replay(UUID userId, NewPractice practice) {
        PracticeJpaRepository.Requested row = practices.requested(userId, practice.requestId()).orElse(null);
        if (row == null) {
            return null;
        }
        String stored = row.getRequestFingerprint();
        if (stored != null && !practice.fingerprint().equals(stored.strip())) {
            return new Started(StartOutcome.FINGERPRINT_MISMATCH, null);
        }
        return new Started(StartOutcome.REPLAYED, find(userId, row.getId()));
    }

    /**
     * 보관함의 영상 행을 잡는다 — 삭제·파기가 같은 행을 잡으므로 겹쳐도 하나만 성공한다. 없거나 남의 것이거나
     * 파일이 파기됐으면 거짓이다.
     */
    private boolean lockUsableVideo(UUID userId, UUID videoId) {
        if (videoId == null) {
            return false;
        }
        return !NativeTuples.list(entityManager.createNativeQuery("""
                SELECT id FROM videos
                WHERE id=:videoId AND user_id=:userId AND purged_at IS NULL
                FOR UPDATE
                """, Tuple.class)
                .setParameter("videoId", videoId)
                .setParameter("userId", userId)).isEmpty();
    }

    /** 묶음의 첫 행을 잡는다 — 겹쳐 온 이어하기·재시도가 여기서 줄을 선다. */
    private void lockGroup(UUID rootId) {
        practices.lockGroup(rootId);
    }

    /** 묶음에 닫히지 않은 회차. 없으면 {@code null}. */
    private UUID openPracticeOf(UUID rootId) {
        List<UUID> rows = practices.open(rootId, Limit.of(1));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private String currentStage(UUID practiceId) {
        return practices.stage(practiceId);
    }

    private String closeReason(UUID practiceId) {
        return practices.closeReason(practiceId);
    }

    /** 무료 코칭 한 번을 썼다는 표시. 회차가 늘지 않는 다시 분석을 {@link #FREE_COACHING_SESSIONS_SINCE} 가 세게 한다. */
    private void markUse(UUID userId, Instant now) {
        entityManager.createQuery("""
                insert into PracticeDeletionMarkEntity (id, userId, practiceCreatedAt, fromReading, deletedAt)
                values (:id, :userId, :now, false, :now)
                """)
                .setParameter("id", UUID.randomUUID())
                .setParameter("userId", userId)
                .setParameter("now", now)
                .executeUpdate();
    }

    /** 회차를 만드는 트랜잭션의 첫 문장. 활성인지는 묻지 않는다 — 없는 자료는 아래의 주인 확인이 가른다. */
    private void lockOwner(UUID userId) {
        accountRows.lockRow(userId);
    }

    /**
     * 하루 한도를 다 썼는가. 게스트는 분석 요청과 영상 없이 시작한 대화를 함께 센다. {@link #lockOwner} 뒤에 세므로 겹쳐 온 시작이
     * 함께 한도를 넘지 못한다.
     */
    private boolean overQuota(UUID userId, Quota quota) {
        if (quota == null) {
            return false;
        }
        if (quota.kind() == Quota.Kind.SESSIONS) {
            // 무료 코칭 한도(SOMA-818): 오늘 만든 회차 수. 영상 있는·없는 코칭과 이어하기가 모두 든다.
            Number sessions = (Number) entityManager.createNativeQuery(FREE_COACHING_SESSIONS_SINCE)
                    .setParameter("userId", userId)
                    .setParameter("since", quota.since().atOffset(ZoneOffset.UTC))
                    .getSingleResult();
            return sessions.intValue() >= quota.limit();
        }
        return jobs.countEnqueuedSince(userId, ANALYZE, quota.since()) + practices.countTalks(userId, quota.since()) >= quota.limit();
    }

    private void insertPractice(UUID id, UUID rootId, int ordinal, UUID userId, NewPractice practice, Instant now) {
        insertPractice(id, rootId, ordinal, userId, practice, now, "analyzing");
    }

    private void insertPractice(UUID id, UUID rootId, int ordinal, UUID userId, NewPractice practice, Instant now,
            String stage) {
        // 회차를 만드는 요청의 말. 분석이 끝난 뒤 첫 질문을 미리 쓸 때 이 값으로 쓴다(V84, SOMA-946).
        practices.insert(id, userId, practice.videoId(), rootId, ordinal, stage, practice.experienceVersion(),
                practice.requestId(), practice.fingerprint(), practice.situation(), practice.characterContext(),
                practice.goal(), practice.blockageKind(), practice.subBranch(), practice.blockageNote(), practice.title(),
                practice.sessionPurpose(), practice.faceMosaic(), practice.videoPurgeAfter(), OutputLanguage.current().getLanguage(), now);
    }

    private static List<String> tags(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return List.copyOf(JsonMapper.builderWithJackson2Defaults().build()
                    .readValue(raw, new tools.jackson.core.type.TypeReference<List<String>>() { }));
        } catch (Exception unreadable) {
            return List.of();
        }
    }

    private static JobView jobOf(Tuple row) {
        UUID jobId = row.get("job_id", UUID.class);
        return jobId == null ? null : new JobView(jobId, row.get("job_status", String.class),
                row.get("failure_reason", String.class), row.get("attempt_count", Integer.class));
    }

    private static PracticeView view(Tuple row) {
        // 첫 질문이 저장되기 전의 열린 대화는 내주지 않는다(SOMA-780). 서버가 첫 질문을 미리 쓰는 동안 대화 행이 먼저 생기는데,
        // 이미 깔린 앱은 연습에 대화가 보이면 시작 요청을 보내지 않고 빈 대화를 한 번만 읽어 빈 화면에 멈춘다.
        // 보이지 않으면 앱이 시작 요청을 보내고, 서버는 쓰는 중인 첫 질문을 기다려 돌려준다(실패해 빈 채로 남았으면 새로 쓴다).
        UUID conversationId = row.get("conversation_id", UUID.class);
        String conversationStatus = row.get("conversation_status", String.class);
        int conversationCount = ((Number) row.get("conversation_count")).intValue();
        if (conversationId != null && conversationCount == 0 && !"closed".equals(conversationStatus)) {
            conversationId = null;
            conversationStatus = null;
        }
        return new PracticeView(
                row.get("id", UUID.class),
                row.get("root_id", UUID.class),
                row.get("ordinal", Integer.class),
                row.get("video_id", UUID.class),
                row.get("poster_key", String.class),
                null,
                row.get("stage", String.class),
                row.get("close_reason", String.class),
                row.get("experience_version", String.class),
                row.get("situation", String.class),
                row.get("character_context", String.class),
                row.get("goal", String.class),
                row.get("blockage_kind", String.class),
                row.get("sub_branch", String.class),
                row.get("blockage_detail", String.class),
                row.get("created_at", Instant.class),
                row.get("analysis_status", String.class),
                conversationId,
                conversationStatus,
                conversationCount,
                row.get("note_id", UUID.class),
                row.get("note_title", String.class),
                row.get("note_kind", String.class),
                jobOf(row),
                // 새 표는 회차당 대화 하나다 — 이전 대화는 옛 자료를 읽는 호환 경로에서만 나온다.
                List.of(),
                row.get("session_purpose", String.class),
                row.get("video_duration_ms", Integer.class));
    }
}
