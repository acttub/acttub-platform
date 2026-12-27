package com.acttub.actingapi.coaching.practice;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.coaching.practice.PracticeJpaRepository.VideoPurge;
import com.acttub.actingapi.coaching.practice.PracticeViews.GroupView;
import com.acttub.actingapi.coaching.practice.PracticeViews.JobView;
import com.acttub.actingapi.coaching.practice.PracticeViews.PracticeDayView;
import com.acttub.actingapi.coaching.practice.PracticeViews.PracticeView;
import com.acttub.actingapi.coaching.practice.PracticeViews.StatusView;
import com.acttub.actingapi.coaching.practice.PracticeViews.AnalysisView;
import com.acttub.actingapi.integration.observation.VideoRecord;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.JacksonException;
import com.acttub.actingapi.platform.ledger.AiJobLedger;
import com.acttub.actingapi.platform.schema.AiJobKind;
import com.acttub.actingapi.platform.web.OutputLanguage;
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
 * <p>조회와 쓰기 문장은 {@link PracticeJpaRepository}에 두고 여기서 트랜잭션과 응답 조립을 맡는다.
 */
@Repository
class PracticeRepository {
    private static final String ANALYZE = AiJobKind.ANALYZE.dbValue();

    /**
     * @param requestId 기기가 만든 요청 id. {@code (user_id, request_id)} 유일이라 재전송이 회차를 둘 만들지 않는다
     * @param fingerprint 생성 본문의 지문. 같은 id 에 다른 지문이면 {@link StartOutcome#FINGERPRINT_MISMATCH}
     * @param title 새 묶음의 제목(첫 행). 시작만 쓰고 이어하기는 {@code null} 이며 묶음 제목을 건드리지 않는다
     */
    record NewPractice(
            UUID requestId,
            String fingerprint,
            UUID videoId,
            String experienceVersion,
            String situation,
            String characterContext,
            String goal,
            String blockageKind,
            String subBranch,
            String blockageNote,
            String title,
            String sessionPurpose,
            // 얼굴 가리기. null 이면 끔이고, 이어하기에서는 이어받을 회차의 값이다.
            Boolean faceMosaic,
            // 코칭이 끝나면 영상 파일을 지운다. 늦어도 이때 지우고, null 이면 지우지 않는다.
            Instant videoPurgeAfter) {
    }

    /**
     * 하루 한도. 없으면 {@code null} 이다. 게스트의 분석 한도({@link Kind#ANALYSES})와 무료 이용자의 코칭 한도
     * ({@link Kind#SESSIONS}, SOMA-818 — 오늘 만든 회차 수)가 있다.
     *
     * @param since 한국 시간 오늘 0시
     */
    record Quota(int limit, Instant since, Kind kind) {
        public Quota(int limit, Instant since) {
            this(limit, since, Kind.ANALYSES);
        }

        public enum Kind {
            ANALYSES,
            SESSIONS
        }
    }

    /** @param practice 만들었거나(CREATED) 같은 요청이 이미 만든(REPLAYED) 회차. 그 밖에는 {@code null} */
    record Started(StartOutcome outcome, PracticeView practice) {
    }

    enum StartOutcome {
        CREATED,
        /** 같은 요청 id·같은 지문. 같은 회차다. */
        REPLAYED,
        /** 영상이 없거나 남의 것이거나 파일이 파기됐다. */
        VIDEO_NOT_READY,
        /** 묶음에 닫히지 않은 회차가 있다. */
        IN_PROGRESS,
        /** 게스트의 하루 분석 한도를 넘겼다. */
        QUOTA,
        /** 같은 요청 id·다른 본문. */
        FINGERPRINT_MISMATCH,
        /** 이어받을 회차·재시도할 회차가 없거나 남의 것이다. */
        NOT_FOUND,
        /** 재시도는 실패로 닫힌 회차에만 된다. */
        NOT_FAILED
    }

    record Cancelled(CancelOutcome outcome, PracticeViews.StatusView status) {
    }

    enum CancelOutcome {
        CANCELLED,
        /** 분석이 이미 끝났다(성공·실패). */
        ALREADY_DONE,
        NOT_FOUND
    }

    private final PracticeJpaRepository practices;
    private final GroupNextTakes nextTakes;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;
    private final AiJobLedger jobs;
    private final PracticeStageTransitions stages;

    private final AccountRowLock accountRows;

    PracticeRepository(PracticeJpaRepository practices, GroupNextTakes nextTakes, PlatformTransactionManager transactionManager,
            ObjectMapper mapper, AiJobLedger jobs, PracticeStageTransitions stages, AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.stages = stages;
        this.practices = practices;
        this.nextTakes = nextTakes;
        this.transaction = new TransactionTemplate(transactionManager);
        this.mapper = mapper;
        this.jobs = jobs;
    }

    public AnalysisView analysis(UUID userId, UUID practiceId) {
        var row = practices.analysis(userId, practiceId);
        if (row == null) return null;
        try {
            var record = mapper.readTree(row.record());
            UUID id = row.id();
            boolean structured = VideoRecord.isRecord(record);
            return new AnalysisView(id, row.format(), row.status(),
                    structured ? null : new ObservationPack(id,
                            PracticeAnalysisMapper.observations(record.path("observations")),
                            PracticeAnalysisMapper.uncertainties(record.path("uncertainties"))),
                    structured ? PracticeAnalysisMapper.recordSummary(record) : null);
        } catch (JacksonException failure) {
            throw new IllegalStateException("practice analysis contains invalid JSON", failure);
        }
    }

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

    /** 영상 없는 대화는 분석을 거치지 않고 곧바로 시작한다. */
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

    public UUID existingFromReading(UUID userId, UUID readingSessionId) {
        return practices.practiceOf(userId, readingSessionId);
    }

    /** 이어받을 회차의 묶음을 잠그고 다음 차수를 발급한다. 영상이 없으면 앞 회차의 영상을 쓴다. */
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
            UUID rootId = source.rootId();
            practices.lockGroup(rootId);
            if (openPracticeOf(rootId) != null) {
                return new Started(StartOutcome.IN_PROGRESS, null);
            }
            UUID video = videoId == null ? source.videoId() : videoId;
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
                            practice.faceMosaic() != null ? practice.faceMosaic() : source.faceMosaic(),
                            practice.videoPurgeAfter()),
                    now);
            jobs.enqueue(userId, ANALYZE, id, practice.requestId(), practice.fingerprint(), now);
            return new Started(StartOutcome.CREATED, find(userId, id));
        });
    }

    /** 실패하거나 그만둔 회차만 다시 분석한다. 영상 파기 시한은 지금부터 다시 센다. */
    public Started retryAnalysis(
            UUID userId, UUID practiceId, UUID requestId, String fingerprint, Quota quota, Instant now) {
        return transaction.execute(tx -> {
            lockOwner(userId);
            List<UUID> existing = practices.retryJobs(userId, requestId);
            if (!existing.isEmpty()) {
                return new Started(StartOutcome.REPLAYED, find(userId, existing.getFirst()));
            }
            PracticeJpaRepository.Source source = practices.source(practiceId, userId).orElse(null);
            if (source == null) {
                return new Started(StartOutcome.NOT_FOUND, null);
            }
            UUID rootId = source.rootId();
            practices.lockGroup(rootId);
            String closeReason = practices.closeReason(practiceId);
            if (!"closed".equals(practices.stage(practiceId)) || "conversation_closed".equals(closeReason)) {
                // 다시 분석하는 것은 분석이 닫은 회차(analysis_failed)와 그만둔 회차(cancelled)뿐이다. 대화까지 끝난 회차를
                // analyzing 으로 되돌리면 닫힌 대화가 붙은 채 분석을 다시 돈다(practice.start).
                return new Started(StartOutcome.NOT_FAILED, null);
            }
            UUID open = openPracticeOf(rootId);
            if (open != null) {
                return new Started(StartOutcome.IN_PROGRESS, null);
            }
            // 영상을 지우기로 한 회차는 실패한 뒤 하루가 지나면 영상이 없다. 분석할 것이 없으니 다시 걸지 않는다.
            if (!lockUsableVideo(userId, source.videoId())) {
                return new Started(StartOutcome.VIDEO_NOT_READY, null);
            }
            // 무료 코칭 한도는 사용자가 그만두고 다시 하는 것만 센다. 우리 쪽 실패로 닫힌 회차는 이미 센 그 회차다.
            boolean gaveUp = "cancelled".equals(closeReason);
            if ((gaveUp || quota == null || quota.kind() != Quota.Kind.SESSIONS) && overQuota(userId, quota)) {
                return new Started(StartOutcome.QUOTA, null);
            }
            if (gaveUp) {
                practices.markUse(UUID.randomUUID(), userId, now, false, now);
            }
            stages.retried(practiceId, now);
            practices.rescheduleVideoPurge(practiceId, now.plus(PracticeRules.VIDEO_PURGE_GRACE));
            jobs.enqueue(userId, ANALYZE, practiceId, requestId, fingerprint, now);
            return new Started(StartOutcome.CREATED, find(userId, practiceId));
        });
    }

    public PracticeView find(UUID userId, UUID practiceId) {
        List<Tuple> rows = practices.detail(userId, practiceId);
        return rows.isEmpty() ? null : view(rows.getFirst());
    }

    public StatusView status(UUID userId, UUID practiceId) {
        // 분석을 기다리는 화면이 몇 초마다 부른다 — 영상·대화·노트는 읽지 않는다.
        List<Tuple> rows = practices.status(userId, practiceId);
        if (rows.isEmpty()) {
            return null;
        }
        Tuple row = rows.getFirst();
        return new StatusView(row.get("stage", String.class), row.get("close_reason", String.class),
                row.get("analysis_status", String.class), jobOf(row));
    }

    /** 코칭 노트·완료한 리딩·올린 참여작을 한국 날짜로 묶어 오래된 날부터 센다. */
    public List<PracticeDayView> practiceDays(UUID userId) {
        return practices.practiceDays(userId).stream()
                .map(row -> new PracticeDayView(LocalDate.parse(row.get("day", String.class)), count(row, "coaching"),
                        count(row, "reading"), count(row, "challenge")))
                .toList();
    }

    private static int count(Tuple row, String column) {
        return row.get(column, Number.class).intValue();
    }

    public List<GroupView> groups(UUID userId, String filter, Instant now) {
        List<Tuple> rows;
        if ("favorite".equals(filter)) {
            rows = practices.favorites(userId);
        } else if ("recent30".equals(filter)) {
            rows = practices.recent(userId, now.minus(java.time.Duration.ofDays(30)).atOffset(ZoneOffset.UTC));
        } else {
            rows = practices.groups(userId, "hidden".equals(filter));
        }
        return groupViews(userId, rows);
    }

    private List<GroupView> groupViews(UUID userId, List<Tuple> rows) {
        if (rows.isEmpty()) return List.of();
        Map<UUID, List<Tuple>> byRoot = new LinkedHashMap<>();
        for (Tuple row : rows) {
            byRoot.computeIfAbsent(row.get("root_id", UUID.class), key -> new ArrayList<>()).add(row);
        }
        Map<UUID, String> takes = nextTakes.nextTakes(userId, byRoot.keySet());
        return byRoot.entrySet().stream().map(group -> groupView(group.getValue(), takes.get(group.getKey()))).toList();
    }

    public GroupView group(UUID userId, UUID rootId) {
        List<GroupView> groups = groupViews(userId, practices.group(userId, rootId));
        return groups.isEmpty() ? null : groups.getFirst();
    }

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

    /** 대화가 닫혔거나 시한이 지나도 같은 영상으로 진행 중인 다른 회차가 있으면 그 회차가 닫힐 때까지 기다린다. */
    public List<VideoPurge> dueVideoPurges(Instant now) {
        return practices.dueVideoPurges(now.atOffset(ZoneOffset.UTC));
    }

    List<PracticeViews.PreviousConversation> previous(UUID userId, UUID practiceId) {
        return practices.previous(userId, practiceId);
    }

    public void videoPurged(UUID practiceId) {
        transaction.executeWithoutResult(tx -> practices.videoPurged(practiceId));
    }

    /**
     * 묶음 하나의 회차 행들({@link PracticeJpaRepository#GROUP_ROWS})로 묶음을 짓는다. 진행 중 회차는 닫히지 않은 첫 회차다. {@code practiced_count} 는
     * 노트가 생긴 회차 수로, 필터가 회차를 걸러도 묶음 전체를 센다(SOMA-810).
     */
    private static GroupView groupView(List<Tuple> rows, String nextTake) {
        Tuple first = rows.getFirst();
        List<PracticeView> practices = rows.stream().map(PracticeRepository::view).toList();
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
                count(first, "practiced_count"),
                nextTake,
                rows.getLast().get("video_purged_at", Instant.class));
    }

    /** 같은 요청 id 가 이미 만든 회차. 지문이 다르면 {@link StartOutcome#FINGERPRINT_MISMATCH}. */
    private Started replay(UUID userId, NewPractice practice) {
        PracticeJpaRepository.Requested row = practices.requested(userId, practice.requestId()).orElse(null);
        if (row == null) {
            return null;
        }
        String stored = row.requestFingerprint();
        if (stored != null && !practice.fingerprint().equals(stored.strip())) {
            return new Started(StartOutcome.FINGERPRINT_MISMATCH, null);
        }
        return new Started(StartOutcome.REPLAYED, find(userId, row.id()));
    }

    /**
     * 보관함의 영상 행을 잡는다 — 삭제·파기가 같은 행을 잡으므로 겹쳐도 하나만 성공한다. 없거나 남의 것이거나
     * 파일이 파기됐으면 거짓이다.
     */
    private boolean lockUsableVideo(UUID userId, UUID videoId) {
        return videoId != null && practices.lockUsableVideo(userId, videoId) != null;
    }

    /** 묶음에 닫히지 않은 회차. 없으면 {@code null}. */
    private UUID openPracticeOf(UUID rootId) {
        List<UUID> rows = practices.open(rootId, Limit.of(1));
        return rows.isEmpty() ? null : rows.getFirst();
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
            return (int) practices.sessionsSince(userId, quota.since().atOffset(ZoneOffset.UTC)) >= quota.limit();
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
