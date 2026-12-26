package com.acttub.actingapi.reading.reading.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.reading.reading.app.ActiChatService.Sent;
import com.acttub.actingapi.reading.reading.app.ScriptViews.CharacterView;
import com.acttub.actingapi.reading.reading.app.ScriptViews.LineView;
import com.acttub.actingapi.reading.reading.app.ScriptViews.ScriptView;
import com.acttub.actingapi.reading.reading.domain.ActiChatRules;
import com.acttub.actingapi.support.MutableClock;
import com.acttub.actingapi.support.RecordingLlmTelemetry;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 액티한테 질문하기(reading.acti-chat) — 메모리 저장소와 가짜 모델로 멱등·실패·한도·프롬프트를 본다. */
class ActiChatServiceTest {

    static final ObjectMapper MAPPER = new ObjectMapper();
    static final UUID USER = UUID.randomUUID();
    static final UUID SCRIPT = UUID.randomUUID();
    static final UUID JIMIN = UUID.randomUUID();
    static final UUID SCENE_LINE = UUID.randomUUID();
    static final UUID DIRECTION_LINE = UUID.randomUUID();
    static final UUID DIALOGUE_LINE = UUID.randomUUID();
    static final String ANSWER = """
            <말풍선>「제 집입니다.」(p.1)는 당연한 사실처럼 말해요.</말풍선>
            <말풍선>문을 연 뒤 한 박자 쉬고 말해 보세요.</말풍선>
            <보기>해 볼게요
            다음 줄은요?</보기>
            """;

    MemoryRepository repo;
    FakeModel model;
    RecordingLlmTelemetry telemetry;
    ScriptRepository scripts;
    MutableClock clock;
    ActiChatService service;
    boolean free;

    @BeforeEach
    void setUp() {
        repo = new MemoryRepository();
        model = new FakeModel();
        telemetry = new RecordingLlmTelemetry();
        scripts = mock(ScriptRepository.class);
        when(scripts.find(USER, SCRIPT)).thenReturn(script());
        // 2026-12-26 12:00 KST
        clock = new MutableClock(Instant.parse("2026-12-26T03:00:00Z"));
        free = false;
        service = new ActiChatService(repo, model, scripts, MAPPER, telemetry, clock, userId -> free,
                ActiChatRules.FREE_DAILY, ActiChatRules.DAILY);
    }

    static ScriptView script() {
        return new ScriptView(SCRIPT, "낯선 손님", "paste",
                List.of(new CharacterView(JIMIN, "지민", 0, null, "F1", "f", null, 1, List.of(), false)),
                List.of(new LineView(SCENE_LINE, 1, "scene", null, "1장 현관", null, null, null),
                        new LineView(DIRECTION_LINE, 2, "direction", null, "문을 연다", null, null, null),
                        new LineView(DIALOGUE_LINE, 3, "dialogue", JIMIN, "제 집입니다.", 1, null, null)),
                List.of(), 0, null, null, Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-01T00:00:00Z"));
    }

    Sent send(UUID requestId, String text) {
        return service.send(USER, requestId, text, null, null);
    }

    @Test
    @DisplayName("같은 request_id 로 다시 보내면 모델을 다시 부르지 않고 먼저 받은 답을 준다")
    void replaysSameRequest() {
        UUID request = UUID.randomUUID();
        model.replies.add(ANSWER);

        Sent first = send(request, "오디션만 가면 떨려요");
        Sent again = service.send(USER, request, "다른 글", SCRIPT, null);

        assertThat(first.created()).isTrue();
        assertThat(again.created()).isFalse();
        assertThat(again.answer().id()).isEqualTo(first.answer().id());
        assertThat(again.question().text()).isEqualTo("오디션만 가면 떨려요");
        assertThat(model.calls).isEqualTo(1);
        assertThat(first.answer().bubbles()).hasSize(2);
        assertThat(first.answer().choices()).containsExactly("해 볼게요", "다음 줄은요?");
        assertThat(first.answer().quotes()).as("대본이 없으면 인용 위치가 없다").isEmpty();
        assertThat(first.answer().bubbles().getFirst()).startsWith("「제 집입니다.」는").doesNotContain("(p.1)");
        assertThat(telemetry.steps()).containsExactly(LlmStep.ACTI_CHAT);
    }

    @Test
    @DisplayName("모델이 실패하면 502 acti_chat_failed 이고 질문을 남기지 않아 같은 request_id 로 다시 보낼 수 있다")
    void modelFailureLeavesNothing() {
        UUID request = UUID.randomUUID();
        model.failures.add(new IllegalStateException("blocked"));

        assertThatThrownBy(() -> send(request, "발성이 약하대요"))
                .isInstanceOf(ApiException.class).hasMessage("acti_chat_failed")
                .satisfies(error -> assertThat(((ApiException) error).status()).isEqualTo(502));
        assertThat(repo.rows).isEmpty();

        model.replies.add(ANSWER);
        assertThat(send(request, "발성이 약하대요").created()).isTrue();
        assertThat(repo.rows).hasSize(2);
    }

    @Test
    @DisplayName("말풍선이 없는 답은 쓸 수 없는 답이라 502 이고 질문을 지운다")
    void unusableReplyFails() {
        model.replies.add("<말풍선> </말풍선><보기>네</보기>");

        assertThatThrownBy(() -> send(UUID.randomUUID(), "질문"))
                .isInstanceOf(ApiException.class).hasMessage("acti_chat_failed");
        assertThat(repo.rows).isEmpty();
    }

    @Test
    @DisplayName("같은 request_id 가 5분 안이면 409, 5분이 지난 기다림은 버려진 것으로 보고 지운 뒤 다시 답한다")
    void inProgressAndStale() {
        UUID request = UUID.randomUUID();
        repo.question(request, clock.instant().minus(Duration.ofMinutes(1)));

        assertThatThrownBy(() -> send(request, "질문"))
                .isInstanceOf(ApiException.class).hasMessage("acti_chat_in_progress");

        clock.advance(Duration.ofMinutes(ActiChatRules.STALE_MINUTES));
        model.replies.add(ANSWER);
        Sent sent = send(request, "질문");

        assertThat(sent.created()).isTrue();
        assertThat(repo.rows).hasSize(2);
    }

    @Test
    @DisplayName("저장소가 겹친 질문을 알리면 409 acti_chat_in_progress 다")
    void concurrentQuestionConflicts() {
        repo.forceConflict = true;

        assertThatThrownBy(() -> send(UUID.randomUUID(), "질문"))
                .isInstanceOf(ApiException.class).hasMessage("acti_chat_in_progress");
        assertThat(model.calls).isZero();
    }

    @Test
    @DisplayName("하루 한도: 그 밖의 회원은 한국 시간 자정부터 100개, 무료 한도가 걸리는 회원은 10개이고 어제 것은 세지 않는다")
    void dailyLimits() {
        // 어제(한국 시간) 23시에 보낸 질문 — 오늘 한도에 세지 않는다.
        repo.question(UUID.randomUUID(), Instant.parse("2026-12-25T14:00:00Z"));
        for (int i = 0; i < ActiChatRules.DAILY; i++) {
            repo.question(UUID.randomUUID(), Instant.parse("2026-12-25T15:00:00Z"));
        }
        assertThatThrownBy(() -> send(UUID.randomUUID(), "질문"))
                .isInstanceOf(ApiException.class).hasMessage("acti_chat_daily_limit")
                .satisfies(error -> assertThat(((ApiException) error).status()).isEqualTo(429));

        free = true;
        assertThatThrownBy(() -> send(UUID.randomUUID(), "질문"))
                .isInstanceOf(ApiException.class).hasMessage("free_acti_chat_daily_limit");
        assertThat(model.calls).isZero();
    }

    @Test
    @DisplayName("남은 질문 수는 방금 보낸 질문까지 센 뒤의 값이다")
    void dailyLeftCountsThisQuestion() {
        free = true;
        model.replies.add(ANSWER);

        Sent sent = send(UUID.randomUUID(), "질문");

        assertThat(sent.freeLimited()).isTrue();
        assertThat(sent.dailyLeft()).isEqualTo(ActiChatRules.FREE_DAILY - 1);
        assertThat(service.history(USER, null, ActiChatRules.PAGE).dailyLeft()).isEqualTo(ActiChatRules.FREE_DAILY - 1);
    }

    @Test
    @DisplayName("빈 글·1000자 초과·대본 없는 답장·그 대본에 없는 줄은 422 acti_chat_invalid_message, 없는 대본은 404")
    void rejectsBadInput() {
        assertThatThrownBy(() -> send(UUID.randomUUID(), "  "))
                .isInstanceOf(ApiException.class).hasMessage("acti_chat_invalid_message");
        assertThatThrownBy(() -> send(UUID.randomUUID(), "가".repeat(ActiChatRules.MAX_TEXT + 1)))
                .isInstanceOf(ApiException.class).hasMessage("acti_chat_invalid_message");
        assertThatThrownBy(() -> service.send(USER, UUID.randomUUID(), "질문", null, DIALOGUE_LINE))
                .isInstanceOf(ApiException.class).hasMessage("acti_chat_invalid_message");
        assertThatThrownBy(() -> service.send(USER, UUID.randomUUID(), "질문", SCRIPT, UUID.randomUUID()))
                .isInstanceOf(ApiException.class).hasMessage("acti_chat_invalid_message");
        assertThatThrownBy(() -> service.send(USER, UUID.randomUUID(), "질문", UUID.randomUUID(), null))
                .isInstanceOf(ApiException.class).hasMessage("script_not_found");
        assertThat(repo.rows).isEmpty();
        assertThat(model.calls).isZero();
    }

    @Test
    @DisplayName("대본을 붙이면 <자료>에 제목과 줄이 순서대로 실리고 인용 위치를 준다. 안 붙이면 「붙인 대본 없음」이다. 지시문에 안전 규칙이 있다")
    void instructionCarriesMaterial() {
        model.replies.add(ANSWER);
        model.replies.add(ANSWER);

        Sent withScript = service.send(USER, UUID.randomUUID(), "이 줄 어떻게 해요?", SCRIPT, DIALOGUE_LINE);
        String attached = model.instructions.get(0);
        send(UUID.randomUUID(), "대본 없이 물어요");
        String bare = model.instructions.get(1);

        assertThat(attached).contains("숨 참기·과호흡·몸을 해치는 방법, 실제 상처를 떠올리게 강요하는 방법은 권하지 않는다.");
        assertThat(attached).contains("<자료>\n대본 제목: 낯선 손님\n\n[장면] 1장 현관\n(지문) 문을 연다\n지민: 제 집입니다.\n</자료>");
        assertThat(bare).endsWith("<자료>\n붙인 대본 없음\n</자료>");
        assertThat(model.turns.get(0).getLast().text()).isEqualTo("[답장: 지민 「제 집입니다.」] 이 줄 어떻게 해요?");
        assertThat(withScript.answer().quotes())
                .singleElement()
                .satisfies(quote -> {
                    assertThat(quote.lineId()).isEqualTo(DIALOGUE_LINE);
                    assertThat(quote.lineIndex()).isEqualTo(2);
                    assertThat(quote.bubble()).isZero();
                });
        assertThat(withScript.answer().bubbles().getFirst()).contains("(p.1)");
        assertThat(withScript.question().scriptId()).isEqualTo(SCRIPT);
        assertThat(withScript.question().replyToLineId()).isEqualTo(DIALOGUE_LINE);
    }

    @Test
    @DisplayName("모델에는 답이 있는 지난 메시지 30개와 이번 질문을 오래된 순으로 보내고, 답은 태그 꼴로 되살린다")
    void sendsRecentHistory() {
        for (int i = 0; i < 20; i++) {
            model.replies.add("<말풍선>답 " + i + "</말풍선><보기>보기 " + i + "</보기>");
            send(UUID.randomUUID(), "질문 " + i);
            clock.advance(Duration.ofSeconds(10));
        }
        repo.question(UUID.randomUUID(), clock.instant());
        model.replies.add(ANSWER);

        send(UUID.randomUUID(), "마지막 질문");

        List<ActiChatModel.Turn> turns = model.turns.getLast();
        assertThat(turns).hasSize(ActiChatRules.HISTORY + 1);
        assertThat(turns.getFirst()).isEqualTo(new ActiChatModel.Turn(true, "질문 5"));
        assertThat(turns.get(1)).isEqualTo(new ActiChatModel.Turn(false, "<말풍선>답 5</말풍선>\n<보기>보기 5</보기>"));
        assertThat(turns.getLast()).isEqualTo(new ActiChatModel.Turn(true, "마지막 질문"));
    }

    @Test
    @DisplayName("기록은 오래된 순이고 커서로 더 앞의 것을 받는다. 남의·없는 커서는 422")
    void pagesHistory() {
        for (int i = 0; i < 3; i++) {
            model.replies.add("<말풍선>답 " + i + "</말풍선>");
            send(UUID.randomUUID(), "질문 " + i);
        }

        ActiChatService.Page last = service.history(USER, null, 4);
        ActiChatService.Page earlier = service.history(USER, last.messages().getFirst().id(), 4);

        assertThat(last.messages()).extracting(ActiChatService.Message::text)
                .containsExactly("질문 1", "답 1", "질문 2", "답 2");
        assertThat(last.hasMore()).isTrue();
        assertThat(earlier.messages()).extracting(ActiChatService.Message::text).containsExactly("질문 0", "답 0");
        assertThat(earlier.hasMore()).isFalse();
        assertThatThrownBy(() -> service.history(USER, UUID.randomUUID(), 4))
                .isInstanceOf(ApiException.class).hasMessage("acti_chat_invalid_cursor");
    }

    static class FakeModel implements ActiChatModel {
        final Deque<String> replies = new ArrayDeque<>();
        final Deque<RuntimeException> failures = new ArrayDeque<>();
        final List<String> instructions = new ArrayList<>();
        final List<List<Turn>> turns = new ArrayList<>();
        int calls;

        @Override
        public Reply reply(String instruction, List<Turn> turns) {
            calls++;
            instructions.add(instruction);
            this.turns.add(List.copyOf(turns));
            if (!failures.isEmpty()) {
                throw failures.removeFirst();
            }
            return new Reply(Objects.requireNonNull(replies.pollFirst(), "no fake reply left"), "fake-model");
        }
    }

    /** 저장소 계약을 메모리로 흉내 낸다 — 한 사람만 다룬다. */
    static class MemoryRepository implements ActiChatRepository {
        final List<Row> rows = new ArrayList<>();
        long seq;
        boolean forceConflict;

        void question(UUID requestId, Instant at) {
            rows.add(new Row(UUID.randomUUID(), ++seq, requestId, ACTOR, "기다리는 질문", null, null, null, null, at));
        }

        private boolean answered(Row row) {
            return !row.actor() || rows.stream().anyMatch(other -> !other.actor() && other.requestId().equals(row.requestId()));
        }

        @Override
        public List<Row> byRequest(UUID userId, UUID requestId) {
            return rows.stream().filter(row -> row.requestId().equals(requestId)).sorted(Comparator.comparingLong(Row::seq)).toList();
        }

        @Override
        public Row find(UUID userId, UUID id) {
            return rows.stream().filter(row -> row.id().equals(id)).findFirst().orElse(null);
        }

        @Override
        public List<Row> page(UUID userId, Long beforeSeq, int limit) {
            return rows.stream()
                    .filter(this::answered)
                    .filter(row -> beforeSeq == null || row.seq() < beforeSeq)
                    .sorted(Comparator.comparingLong(Row::seq).reversed())
                    .limit(limit)
                    .toList();
        }

        @Override
        public int countQuestionsSince(UUID userId, Instant since) {
            return (int) rows.stream().filter(Row::actor).filter(row -> !row.createdAt().isBefore(since)).count();
        }

        @Override
        public Admission admit(UUID userId, NewMessage question, Instant since, int limit) {
            if (countQuestionsSince(userId, since) >= limit) {
                return Admission.OVER_LIMIT;
            }
            if (forceConflict || rows.stream().anyMatch(row -> row.actor() && row.requestId().equals(question.requestId()))) {
                return Admission.CONFLICT;
            }
            rows.add(row(question));
            return Admission.ADMITTED;
        }

        @Override
        public boolean insertAnswer(UUID userId, NewMessage answer) {
            if (rows.stream().anyMatch(row -> !row.actor() && row.requestId().equals(answer.requestId()))) {
                return false;
            }
            rows.add(row(answer));
            return true;
        }

        @Override
        public void deleteQuestion(UUID userId, UUID id) {
            rows.removeIf(row -> row.id().equals(id) && !answered(row));
        }

        private Row row(NewMessage message) {
            return new Row(message.id(), ++seq, message.requestId(), message.role(), message.body(), message.reply(),
                    message.scriptId(), message.scriptId() == null ? null : "낯선 손님", message.replyToLineId(),
                    message.createdAt());
        }
    }
}
