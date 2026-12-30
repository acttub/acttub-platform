package com.acttub.actingapi.coaching.coach.app;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/**
 * 0.1.0 회차의 코치 대화 저장소 — {@code coach_conversations}·{@code coach_messages}·{@code coach_notes} (practice.coach,
 * practice.note).
 *
 * <p><b>회차에 대화는 하나다.</b> 열린 대화는 같은 id 로 재개하고, 닫힌 뒤 다시 코칭하려면 새 회차다(practice.resume).
 *
 * <p>멱등은 두 자리다: 시작은 {@code start_request_id}, 배우 메시지는 {@code (conversation_id, request_id)} 다. 같은
 * 요청 id 에 다른 본문이면 422 {@code request_fingerprint_mismatch} 라 지문을 함께 둔다.
 *
 * <p><b>바깥 호출(LLM)은 트랜잭션 밖이다</b>(CONTRACT §5-4). 저장할 때 {@code state_revision} 이 읽은 값과 다르면
 * 아무것도 쓰지 않고 409 {@code conversation_conflict} 다 — 화면은 입력을 보존한 채 최신 대화를 다시 읽는다.
 */
public interface ConversationRepository {

    /**
     * 회차의 대화를 엔진이 쓰는 모양으로 읽는다. 대화가 아직 없으면 {@code conversationId} 가 {@code null} 이고
     * 스냅샷은 빈 대화다.
     *
     * @return 회차가 없거나 남의 것이면 {@code null}
     */
    Loaded loadByPractice(UUID userId, UUID practiceId);

    /** 대화 id 로 읽는다. 없거나 남의 것이면 {@code null}. */
    Loaded loadByConversation(UUID userId, UUID conversationId);

    /**
     * 회차를 만든 요청의 말(Accept-Language 의 언어, 예: {@code ko}, {@code en}). 첫 질문을 미리 쓸 때 쓴다(SOMA-946).
     *
     * @return 회차가 없거나 남의 것이거나 말을 저장하기 전에 만든 회차면 {@code null}
     */
    String practiceLanguage(UUID userId, UUID practiceId);

    /**
     * @param stage 회차의 진행. 코치는 {@code conversing} 에서만 시작한다
     */
    record Loaded(
            UUID practiceId,
            UUID conversationId,
            String stage,
            CoachSessionSnapshot session) {
    }

    /**
     * 대화를 연다 — 회차당 하나다. 그 사이에 다른 요청이 먼저 열었으면 그 대화의 id 를 돌려준다.
     */
    UUID open(UUID practiceId, UUID startRequestId, Instant now);

    /**
     * 시작 응답(코치의 첫 말)을 저장한다. 같은 대화에 이미 턴이 있으면 아무것도 쓰지 않는다 — 시작 재전송이
     * 턴을 늘리지 않는다. closeReason이 있으면 첫 안내와 함께 대화와 회차도 닫는다.
     *
     * @param note 닫으며 남기는 노트. 없으면 {@code null}. 저장은 {@link #appendTurn} 과 같다
     */
    void saveOpening(UUID conversationId, String coachMessage, JsonNode state, String closeReason, NewNote note, Instant now);

    /**
     * 같은 요청 id 가 이미 만든 턴. 지문이 다르면 {@link Replay#mismatch()} 가 참이다.
     *
     * @return 그런 요청이 없으면 {@code null}
     */
    Replay findReplay(UUID conversationId, UUID requestId, String fingerprint);

    /** @param coachMessage 그 요청이 만든 코치 응답. 지문이 어긋나면 {@code null} */
    record Replay(boolean mismatch, String coachMessage, String status, String closeReason, long revision, int turnCount) {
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
    Saved appendTurn(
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
            Instant now);

    record Saved(long revision, String status, String closeReason, int coachReplyCount) {
    }

    /**
     * 저장 직전에 본 계정이 활성이 아니다 — 바깥 호출이 도는 사이에 다른 기기의 탈퇴가 끝났다
     * (practice.coach "대화 중 탈퇴: 그 뒤 도착한 코치 응답이 저장되지 않는다").
     *
     * <p>무엇을 응답할지는 부르는 자리가 정한다(ADR-018). 예외인 것은 <b>정상 갈래와 갈라야 하기</b>
     * 때문이다 — {@code null} 은 이미 "동시 저장이 이겼다"(409)라는 뜻을 갖고 있다.
     */
    class OwnerNotActive extends RuntimeException {
        public OwnerNotActive() {
            super("conversation owner is not active");
        }
    }

    /**
     * 노트에 「대사별로 본 것」을 붙인다(SOMA-900, Pro). 노트가 이미 저장된 뒤 따로 부른다. 노트가 없으면 아무것도 쓰지
     * 않는다.
     *
     * @param lineNotes {@code [{line, seen, try}]}
     */
    void saveLineNotes(UUID conversationId, JsonNode lineNotes);

    /**
     * 닫힌 대화를 같은 대화로 다시 연다(SOMA-782 대화 이어하기). 상태를 열림으로, 회차를 대화 중으로 돌리고
     * {@code state} 를 저장하며 revision 을 하나 올린다. 대화가 닫혀 있지 않거나 revision 이 다르면 아무것도
     * 쓰지 않고 {@code null} 이다. 새 대화·새 회차를 만들지 않는다.
     *
     * @throws PracticeInProgress 같은 묶음에 닫히지 않은 다른 회차가 있다. 아무것도 쓰지 않았다
     */
    Saved reopen(UUID conversationId, long expectedRevision, JsonNode state, Instant now);

    /** 다시 열 회차의 묶음에 닫히지 않은 다른 회차가 있다 — 묶음당 진행 중 회차는 하나다(practice.resume). */
    class PracticeInProgress extends RuntimeException {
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

    /** 노트 하나. 없으면 {@code null}. */
    NoteView note(UUID userId, UUID practiceId);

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

    /** 대화 하나를 턴과 함께 읽는다(화면의 복귀·이전 대화 보기). 없거나 남의 것이면 {@code null}. */
    ConversationView conversation(UUID userId, UUID conversationId);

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
}
