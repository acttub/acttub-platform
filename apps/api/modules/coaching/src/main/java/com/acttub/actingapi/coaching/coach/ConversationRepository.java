package com.acttub.actingapi.coaching.coach;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.coaching.practice.GroupNextTakes;
import com.acttub.actingapi.coaching.practice.PracticeOwners;
import com.acttub.actingapi.coaching.practice.PracticeStageTransitions;
import com.acttub.actingapi.coaching.report.PracticeNote;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.acttub.actingapi.platform.json.LenientJson;
import tools.jackson.databind.json.JsonMapper;

/**
 * 0.1.0 코치 대화의 저장소. 엔진이 쓰는 {@link CoachSessionSnapshot} 을 {@code practices}·{@code analyses}·
 * {@code videos}·{@code coach_conversations}·{@code coach_messages} 에서 만들어 준다 — 그래야 행동 규칙(상한·첫 응답·
 * 상태 json)을 그대로 쓰면서 저장만 새 표로 옮길 수 있다.
 *
 * <p><b>쓰기는 대화 행을 잠그고 {@code state_revision} 을 다시 본다.</b> 바깥 호출(LLM)이 도는 사이에 다른 요청이
 * 저장했으면 이번 저장은 아무것도 쓰지 않는다(409 {@code conversation_conflict}).
 */
@Repository
public class ConversationRepository implements GroupNextTakes {
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    private final PracticeOwners owners;
    private final CoachConversationJpaRepository conversations;
    private final CoachMessageJpaRepository messages;
    private final CoachNoteJpaRepository notes;
    private final TransactionTemplate transaction;
    private final PracticeStageTransitions stages;

    private final AccountRowLock accountRows;

    ConversationRepository(PracticeOwners owners, CoachConversationJpaRepository conversations,
            CoachMessageJpaRepository messages, CoachNoteJpaRepository notes,
            PlatformTransactionManager transactionManager, PracticeStageTransitions stages,
            AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.stages = stages;
        this.owners = owners;
        this.conversations = conversations;
        this.messages = messages;
        this.notes = notes;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * @param stage 회차의 진행. 코치는 {@code conversing} 에서만 시작한다
     */
    record Loaded(
            UUID practiceId,
            UUID conversationId,
            String stage,
            CoachSessionSnapshot session) {
    }

    /** @param coachMessage 그 요청이 만든 코치 응답. 지문이 어긋나면 {@code null} */
    record Replay(boolean mismatch, String coachMessage, String status, String closeReason, long revision, int turnCount) {
    }

    record Saved(long revision, String status, String closeReason, int coachReplyCount) {
    }

    /**
     * 저장 직전에 본 계정이 활성이 아니다 — 바깥 호출이 도는 사이에 다른 기기의 탈퇴가 끝났다
     * (practice.coach "대화 중 탈퇴: 그 뒤 도착한 코치 응답이 저장되지 않는다").
     *
     * <p>무엇을 응답할지는 부르는 자리가 정한다(ADR-018). 예외인 것은 <b>정상 갈래와 갈라야 하기</b>
     * 때문이다 — {@code null} 은 이미 "동시 저장이 이겼다"(409)라는 뜻을 갖고 있다.
     */
    static class OwnerNotActive extends RuntimeException {
        public OwnerNotActive() {
            super("conversation owner is not active");
        }
    }

    /** 다시 열 회차의 묶음에 닫히지 않은 다른 회차가 있다 — 묶음당 진행 중 회차는 하나다(practice.resume). */
    static class PracticeInProgress extends RuntimeException {
        public PracticeInProgress() {
            super("another practice of the group is open");
        }
    }

    /**
     * 대화가 닫힐 때 남기는 노트(practice.note).
     *
     * @param kind {@code action}(제안 있음)·{@code observation}(제목만)·{@code record_only}(둘 다 없음)
     * @param title 이번 버릇. 없으면 {@code null}
     * @param summaryQuotes 배우의 말과 코치가 본 것의 인용 {@code [{quote, kind, source_ref}]}
     * @param nextTake 다음 촬영 제안. 없으면 {@code null}
     * @param corrections 배우가 아니라고 한 것(정정·반박)
     */
    record NewNote(String kind, String title, JsonNode summaryQuotes, String nextTake, JsonNode corrections, long sourceRevision) {
    }

    record NoteView(
            UUID id,
            UUID conversationId,
            String format,
            String kind,
            String title,
            JsonNode summaryQuotes,
            String nextTake,
            JsonNode actorWords,
            JsonNode corrections,
            JsonNode tags,
            boolean fallback,
            long sourceRevision,
            JsonNode legacyReport,
            Instant createdAt,
            // Pro 「대사별로 본 것」(SOMA-900). 없으면 빈 배열이다.
            JsonNode lineNotes) {

        public NoteView(UUID id, UUID conversationId, String format, String kind, String title, JsonNode summaryQuotes,
                String nextTake, JsonNode actorWords, JsonNode corrections, JsonNode tags, boolean fallback,
                long sourceRevision, JsonNode legacyReport, Instant createdAt) {
            this(id, conversationId, format, kind, title, summaryQuotes, nextTake, actorWords, corrections, tags,
                    fallback, sourceRevision, legacyReport, createdAt, null);
        }
    }

    record ConversationView(
            UUID id,
            UUID practiceId,
            String status,
            String closeReason,
            long revision,
            Instant createdAt,
            List<Turn> turns,
            // 목적별 코칭(SOMA-719). 목적 없이 시작한 대화와 옛 대화는 null.
            PurposeView purpose,
            // 목적 없는 질문 대화의 지금 질문 예시 답 1~2개. 없으면 빈 목록이다.
            List<String> answerExamples) {

        public ConversationView {
            answerExamples = answerExamples == null ? List.of() : List.copyOf(answerExamples);
        }

        public ConversationView(UUID id, UUID practiceId, String status, String closeReason, long revision,
                Instant createdAt, List<Turn> turns) {
            this(id, practiceId, status, closeReason, revision, createdAt, turns, null, List.of());
        }
    }

    /** @param role {@code actor}·{@code coach}(저장은 옛 값과 같은 {@code ai} 다) */
    record Turn(int turnIndex, String role, String text, Instant createdAt) {
    }

    /** 대화가 아직 없으면 빈 세션으로 회차를 연다. */
    public Loaded loadByPractice(UUID userId, UUID practiceId) {
        return load(conversations.byPractice(userId, practiceId));
    }

    public Loaded loadByConversation(UUID userId, UUID conversationId) {
        return load(conversations.byConversation(userId, conversationId));
    }

    public String practiceLanguage(UUID userId, UUID practiceId) {
        return conversations.practiceLanguage(userId, practiceId);
    }

    private Loaded load(CoachConversationJpaRepository.Session row) {
        if (row == null) return null;
        UUID conversationId = row.conversationId();
        Integer revision = row.stateRevision();
        JsonNode state = json(row.state());
        // 처음 들어간 빈 상태만 엔진이 새로 조립한다. 진행된 대화가 비어 있어도 손대지 않는다.
        if (state != null && state.isObject() && state.isEmpty() && revision.longValue() == 0) {
            state = null;
        }
        return new Loaded(row.practiceId(), conversationId, row.stage(), new CoachSessionSnapshot(
                conversationId == null ? UUID.randomUUID() : conversationId, row.practiceId(), row.userId(),
                json(row.record()), row.situation(), row.characterContext(), row.goal(),
                row.durationMs() == null ? 0 : row.durationMs(), row.blockageKind(), row.subBranch(), row.blockageDetail(),
                row.status() == null ? "open" : row.status(), row.closeReason(),
                conversationId == null ? List.of() : messages.spoken(conversationId), PriorContext.EMPTY,
                row.experienceVersion(), revision == null ? 0L : revision.longValue(), state, null, row.sessionPurpose()));
    }

    public UUID open(UUID practiceId, UUID startRequestId, Instant now) {
        return transaction.execute(tx -> {
            conversations.open(UUID.randomUUID(), practiceId, startRequestId, now);
            return conversations.ofPractice(practiceId);
        });
    }

    /**
     * 시작 응답(코치의 첫 말)을 저장한다. 같은 대화에 이미 턴이 있으면 아무것도 쓰지 않는다 — 시작 재전송이
     * 턴을 늘리지 않는다. closeReason이 있으면 첫 안내와 함께 대화와 회차도 닫는다.
     *
     * @param note 닫으며 남기는 노트. 없으면 {@code null}. 저장은 {@link #appendTurn} 과 같다
     */
    public void saveOpening(UUID conversationId, String coachMessage, JsonNode state, String closeReason, NewNote note,
            Instant now) {
        transaction.executeWithoutResult(tx -> {
            if (!lockActiveOwner(conversationId)) return;
            conversations.lock(conversationId);
            if (messages.turns(conversationId) > 0) {
                return;
            }
            insertMessage(conversationId, 0, "ai", coachMessage, null, null, now);
            conversations.saveOpening(conversationId, state == null ? "{}" : text(state), closeReason, now);
            if (closeReason != null) {
                stages.conversationClosed(conversationId, now);
            }
            saveNote(conversationId, note, now);
        });
    }

    public Replay findReplay(UUID conversationId, UUID requestId, String fingerprint) {
        CoachMessageJpaRepository.Replayed row = messages.replayed(conversationId, requestId).orElse(null);
        if (row == null) {
            return null;
        }
        String stored = row.requestFingerprint();
        if (stored != null && !fingerprint.equals(stored.strip())) {
            return new Replay(true, null, null, null, 0L, 0);
        }
        long laterReplies = row.laterReplies();
        return new Replay(
                false,
                row.coachMessage(),
                laterReplies == 0 ? row.status() : "open",
                laterReplies == 0 ? row.closeReason() : null,
                row.stateRevision() - laterReplies,
                (int) row.responseTurnCount());
    }

    /**
     * 배우 메시지와 코치 응답을 한 턴으로 저장하고 상태를 갈아 끼운다.
     *
     * @param expectedRevision 엔진을 부르기 전에 읽은 값. 저장 시점에 다르면 아무것도 쓰지 않는다
     * @param note 닫으며 남기는 노트. 없으면 {@code null}. 답과 한 트랜잭션에서 써서 닫힌 대화에 노트만 빠지지 않게 한다.
     *             이어 가던 대화가 다시 정리되면 있던 노트를 고친다(SOMA-782) — 노트 id·만든 시각은 그대로여서 일지 연결과
     *             도움됨 평가가 끊기지 않고, 대사별 메모는 비운다
     * @return 충돌이면 {@code null}
     */
    public Saved appendTurn(
            UUID conversationId,
            long expectedRevision,
            UUID requestId,
            String fingerprint,
            String actorText,
            String coachMessage,
            JsonNode state,
            String status,
            String closeReason,
            NewNote note,
            Instant now) {
        return transaction.execute(tx -> {
            if (!lockActiveOwner(conversationId)) return null;
            // 대화 행과 함께 계정 상태를 본다 — 바깥 호출이 도는 사이에 다른 기기의 탈퇴가 끝났으면 그 뒤에
            // 도착한 코치 응답을 저장하지 않는다(practice.coach, specs/practice 「이관·삭제·탈퇴」). 분석의
            // `PracticeAnalysisStore.complete` 가 같은 자리에서 같은 확인을 한다.
            CoachConversationJpaRepository.Locked row = conversations.lockState(conversationId).orElse(null);
            if (row == null) {
                return null;
            }
            // 바깥 호출이 도는 사이에 다른 요청이 저장했으면 이번 것은 쓰지 않는다.
            if (row.stateRevision() != expectedRevision || !"open".equals(row.status())) {
                return null;
            }
            int nextIndex = messages.nextIndex(conversationId);
            insertMessage(conversationId, nextIndex, "actor", actorText, requestId, fingerprint, now);
            insertMessage(conversationId, nextIndex + 1, "ai", coachMessage, null, null, now);
            conversations.saveTurn(conversationId, state == null ? "{}" : text(state), status, closeReason, now);
            if ("closed".equals(status)) {
                stages.conversationClosed(conversationId, now);
            }
            saveNote(conversationId, note, now);
            return new Saved(expectedRevision + 1, status, closeReason, (int) messages.coachReplies(conversationId));
        });
    }

    private void insertMessage(
            UUID conversationId, int turnIndex, String role, String text, UUID requestId, String fingerprint,
            Instant now) {
        messages.insert(UUID.randomUUID(), conversationId, turnIndex, role, text == null ? "" : text, requestId, fingerprint,
                now);
    }

    /** 닫는 저장과 한 트랜잭션에서 부른다. 배우 말·태그·원문은 예전 생성기가 채우던 칸이라 비운다. */
    private void saveNote(UUID conversationId, NewNote note, Instant now) {
        if (note == null) return;
        notes.upsert(UUID.randomUUID(), conversationId, "v2", note.kind(), note.title(), text(note.summaryQuotes()),
                note.nextTake(), "[]", text(note.corrections()), "[]", false, (int) note.sourceRevision(),
                // 원문이 없으면 SQL NULL 이 아니라 JSON null 이다(옛 노트와 같다).
                "null", now);
    }

    public void saveLineNotes(UUID conversationId, JsonNode lineNotes) {
        transaction.executeWithoutResult(tx -> notes.saveLineNotes(conversationId, text(lineNotes)));
    }

    /**
     * 닫힌 대화를 같은 대화로 다시 연다(SOMA-782 대화 이어하기). 상태를 열림으로, 회차를 대화 중으로 돌리고
     * {@code state} 를 저장하며 revision 을 하나 올린다. 대화가 닫혀 있지 않거나 revision 이 다르면 아무것도
     * 쓰지 않고 {@code null} 이다. 새 대화·새 회차를 만들지 않는다.
     *
     * @throws PracticeInProgress 같은 묶음에 닫히지 않은 다른 회차가 있다. 아무것도 쓰지 않았다
     */
    public Saved reopen(UUID conversationId, long expectedRevision, JsonNode state, Instant now) {
        return transaction.execute(tx -> {
            if (!lockActiveOwner(conversationId)) return null;
            CoachConversationJpaRepository.Locked row = conversations.lockState(conversationId).orElse(null);
            if (row == null) return null;
            if (row.stateRevision() != expectedRevision || !"closed".equals(row.status())) {
                return null;
            }
            // 묶음의 첫 행을 잡아 이어하기·재시도와 줄을 세운다. 묶음당 닫히지 않은 회차는 하나다(uq_practices_open_root).
            conversations.lockRoot(conversationId);
            if (!conversations.otherOpen(conversationId).isEmpty()) {
                throw new PracticeInProgress();
            }
            conversations.reopen(conversationId, state == null ? "{}" : text(state), now);
            stages.conversationReopened(conversationId, now);
            return new Saved(expectedRevision + 1, "open", null, (int) messages.coachReplies(conversationId));
        });
    }

    /**
     * 탈퇴·이관과 같은 사용자 행을 먼저 잠근다. 모델 호출 뒤의 새 주인을 확인하고, 계정 잠금 뒤에도
     * 주인이 같은지 다시 보므로 이관 직전 읽은 게스트의 상태로 회원의 쓰기를 판단하지 않는다.
     * 대화 행 잠금은 항상 이 뒤다. 바깥 모델 호출 중에는 어느 잠금도 잡지 않는다.
     */
    private boolean lockActiveOwner(UUID conversationId) {
        while (true) {
            UUID owner = conversations.currentOwner(conversationId);
            if (owner == null) return false;
            boolean active = accountRows.lockActive(owner);
            if (!owner.equals(conversations.currentOwner(conversationId))) continue;
            if (!active) {
                throw new OwnerNotActive();
            }
            return true;
        }
    }

    @Override
    public Map<UUID, String> nextTakes(UUID userId, Set<UUID> rootIds) {
        Map<UUID, String> result = new HashMap<>();
        for (var row : notes.groupTakes(userId, rootIds.toArray(UUID[]::new))) {
            if (result.containsKey(row.rootId())) continue;
            var next = ActorJournal.answersOf(json(row.answers())).next();
            String text = next == null ? null : next.text();
            if (text == null || text.isBlank()) {
                text = PracticeNote.nextTake(json(row.report()), row.nextTake());
            }
            if (text != null && !text.isBlank()) result.put(row.rootId(), text.strip());
        }
        return result;
    }

    public NoteView note(UUID userId, UUID practiceId) {
        if (!owners.owns(userId, practiceId)) return null;
        NoteView note = view(notes.ofPractice(practiceId).orElse(null));
        return note == null ? legacyNote(userId, practiceId) : note;
    }

    /**
     * 새 표에 노트가 없는 회차의 옛 노트를 <b>새 봉투에 담아</b> 낸다 (specs/practice 「0.1.0 스키마 전환」). 옛 자료를
     * 옮길 때 노트는 새 표로 간 대화(가장 최근 하나)의 것만 따라갔고, 그보다 앞선 대화의 노트는 회차 행의 앞선 대화
     * ({@code practices.previous_conversations}, V109)에 대화마다 가장 최근 것 하나가 있다. 그 가운데 가장 최근 것을 낸다.
     *
     * <p>기존 갈래는 {@code legacy} 형식에 옛 종류(analysis·expression)를 그대로 두고, 신형 노트만 {@code v2}
     * 다 — 이름만 바꾸지 않는다. 원문은 {@code report} 로 그대로 나가 옛 공개 필드를 읽던 화면이 그대로 쓴다.
     * 요약 인용은 비어 있다: 옛 원문에는 발췌와 출처의 짝이 남아 있지 않다.
     */
    private NoteView legacyNote(UUID userId, UUID practiceId) {
        var row = notes.legacy(userId, practiceId);
        if (row == null) return null;
        JsonNode report = json(row.report());
        // 원문이 없거나 읽히지 않는 옛 노트도 연다. 칸은 비고 원문은 null 로 나간다.
        JsonNode body = report == null ? JSON.missingNode() : report;
        boolean modern = "practice_note".equals(row.reportType());
        String mode = LenientJson.asText(body.path("mode"), "record_only");
        return new NoteView(
                row.id(),
                row.conversationId(),
                modern ? "v2" : "legacy",
                modern ? mode : row.reportType(),
                modern
                        ? ("record_only".equals(mode) ? null : plain(body.path("copy").path("title")))
                        : plain(body.path("title")),
                JSON.createArrayNode(),
                modern ? plain(body.path("practice").path("instruction")) : null,
                JSON.createArrayNode(),
                JSON.createArrayNode(),
                JSON.createArrayNode(),
                false,
                row.sourceRevision(),
                report,
                row.createdAt());
    }

    /** 비어 있는 JSON 값은 {@code null} 이다 — 옛 원문의 빈 제목을 빈 문자열로 내보내지 않는다. */
    private static String plain(JsonNode value) {
        return value == null || value.isMissingNode() || value.isNull() || LenientJson.asText(value).isBlank()
                ? null
                : LenientJson.asText(value);
    }

    private static NoteView view(CoachNoteJpaRepository.Stored row) {
        if (row == null) {
            return null;
        }
        return new NoteView(
                row.id(),
                row.conversationId(),
                row.format(),
                row.kind(),
                row.title(),
                json(row.summaryQuotes()),
                row.nextTake(),
                json(row.actorWords()),
                json(row.corrections()),
                json(row.tags()),
                row.fallback(),
                row.sourceRevision(),
                json(row.legacyReport()),
                row.createdAt(),
                json(row.lineNotes()));
    }

    public ConversationView conversation(UUID userId, UUID conversationId) {
        var row = conversations.header(userId, conversationId);
        if (row == null) return legacyConversation(userId, conversationId);
        List<Turn> turns = messages.shown(conversationId).stream()
                .map(turn -> new Turn(turn.turnIndex(), shownRole(turn.role()), turn.text(), turn.createdAt()))
                .toList();
        JsonNode state = json(row.state());
        return new ConversationView(row.id(), row.practiceId(), row.status(), row.closeReason(), row.stateRevision(),
                row.createdAt(), turns, PurposeLoop.view(row.sessionPurpose(), state),
                AnswerExamples.from(row.sessionPurpose(), state));
    }

    /** 코치의 말은 저장할 때 ai, 화면에서는 coach다. */
    private static String shownRole(String role) {
        return "ai".equals(role) ? "coach" : role;
    }

    private static JsonNode json(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return JSON.readTree(raw);
        } catch (Exception unreadable) {
            return null;
        }
    }

    private static String text(JsonNode value) {
        try {
            return value == null ? null : JSON.writeValueAsString(value);
        } catch (Exception failure) {
            throw new IllegalStateException("failed to write conversation json", failure);
        }
    }

    /**
     * 옛 연습의 앞선 대화 ({@code practices.previous_conversations}, V109, specs/practice 「0.1.0 스키마 전환」). <b>한 연습에
     * 대화가 여럿인 옛 자료</b>의 "이전 대화" 가 이 경로로 열린다 — 최근 하나로 자르지 않는다(practice.coach).
     *
     * <p>종료 사유는 옛 어휘를 그대로 낸다. 새 표로 옮긴 대화는 새 어휘를 쓰지만, 앞선 대화는 옛 값 그대로 옮겼고
     * 그 값을 고쳐 보이지 않는다. 다만 상태는 늘 closed 로 낸다 — 답·이어 하기는 대화 표만 보므로 앞선 대화에는
     * 이어 말할 수 없다(practice README 「호환 읽기」).
     */
    private ConversationView legacyConversation(UUID userId, UUID conversationId) {
        var rows = conversations.legacy(userId, conversationId.toString());
        if (rows.isEmpty()) return null;
        var row = rows.getFirst();
        List<Turn> turns = rows.stream()
                .filter(turn -> turn.turnIndex() != null)
                .map(turn -> new Turn(turn.turnIndex(), shownRole(turn.role()), turn.text(), turn.turnCreatedAt()))
                .toList();
        return new ConversationView(row.id(), row.practiceId(), "closed", row.closeReason(), row.stateRevision(),
                row.createdAt(), turns);
    }
}
