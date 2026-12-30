package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.app.ConversationRepository.Loaded;
import com.acttub.actingapi.coaching.coach.app.ConversationRepository.NewNote;
import com.acttub.actingapi.coaching.coach.app.ConversationRepository.Saved;
import com.acttub.actingapi.coaching.coach.domain.CoachTurnSnapshot;
import com.acttub.actingapi.integration.llm.StructuredJson;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.support.MutableClock;
import com.acttub.actingapi.support.RecordingFailureReporter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.coaching.coach.domain.ReplyBudget;

/** practice.coach: 시작·답·재전송·충돌·종료 사유를 저장소와 엔진 사이에서 어떻게 다루는지. */
class ConversationServiceTest {
    final ConversationRepository conversations = mock(ConversationRepository.class);
    final Coach coach = mock(Coach.class);
    final CoachProfile profiles = mock(CoachProfile.class);
    final CoachMemory memory = mock(CoachMemory.class);
    final ConversationClosedListener listener = mock(ConversationClosedListener.class);
    final RecordingFailureReporter failures = new RecordingFailureReporter();
    final MutableClock clock = new MutableClock(Instant.parse("2026-10-20T00:00:00Z"));
    final UUID user = UUID.randomUUID();
    final UUID practice = UUID.randomUUID();
    final UUID conversation = UUID.randomUUID();
    final List<String> streamed = new ArrayList<>();
    final CoachStream stream = new CoachStream() {
        @Override public void begin() { streamed.add("begin"); }
        @Override public void delta(String text) { streamed.add(text); }
    };

    {
        // 회차를 만든 요청의 말(V84). 따로 정하지 않은 시험은 한국어 기기에서 만든 회차다.
        when(conversations.practiceLanguage(user, practice)).thenReturn("ko");
    }

    ConversationService service(ConversationClosedListener closed) {
        return new ConversationService(conversations, coach, clock, closed, profiles, memory, failures, null);
    }

    CoachSessionSnapshot session(String status, String version, JsonNode state, String... turns) {
        var list = new ArrayList<CoachTurnSnapshot>();
        for (int i = 0; i < turns.length; i++) list.add(new CoachTurnSnapshot(i % 2 == 0 ? "ai" : "actor", turns[i]));
        return new CoachSessionSnapshot(UUID.randomUUID(), practice, user, null, "", "", "", 8000, "그 외", "그 외", "",
                status, "", list, PriorContext.EMPTY, version, 2, state, null);
    }

    /** @param endReason 엔진이 세션에 남긴 종료 사유. 열려 있으면 {@code null} */
    CoachResult result(CoachSessionSnapshot session, String message, String status, String endReason) {
        CoachSessionSnapshot after = endReason == null ? session : session.withCoachingState(session.experienceVersion(),
                session.stateRevision(), session.coachingState(), "closed", endReason);
        return new CoachResult(after, new CoachReply(message, status));
    }

    @Test void aStartThatRacedWithAnIdenticalRequestReturnsTheSavedOpening() {
        when(conversations.loadByPractice(user, practice)).thenReturn(new Loaded(practice, null, "conversing", session("open", "three_layers_v1", null)));
        when(conversations.open(eq(practice), any(), any())).thenReturn(conversation);
        when(conversations.loadByConversation(user, conversation))
                .thenReturn(new Loaded(practice, conversation, "conversing", session("open", "three_layers_v1", loopState(), "먼저 저장된 첫 질문")));
        var turn = service(listener).start(user, practice, UUID.randomUUID());
        assertThat(turn.coachMessage()).isEqualTo("먼저 저장된 첫 질문");
        assertThat(turn.coachReplyCount()).isEqualTo(1);
        verify(coach, never()).turn(any(), any(), any(), any());
    }

    @Test void aStreamedStartBeginsTheStreamAndAClosingOpeningWithoutListenerStillWritesTheNote() {
        CoachSessionSnapshot empty = session("open", "three_layers_v1", null);
        CoachSessionSnapshot spoken = session("open", "three_layers_v1", loopState(), "오늘은 여기까지 할게요");
        when(conversations.loadByPractice(user, practice)).thenReturn(new Loaded(practice, null, "conversing", empty));
        when(conversations.open(eq(practice), any(), any())).thenReturn(conversation);
        when(conversations.loadByConversation(user, conversation))
                .thenReturn(new Loaded(practice, conversation, "conversing", empty))
                .thenReturn(new Loaded(practice, conversation, "conversing", session("closed", "three_layers_v1", loopState(), "오늘은 여기까지 할게요")));
        when(coach.turn(any(), isNull(), eq(conversation), eq(stream))).thenReturn(result(spoken, "오늘은 여기까지 할게요", "complete", "turn_budget"));
        var turn = service(null).start(user, practice, UUID.randomUUID(), stream);
        assertThat(streamed).containsExactly("begin");
        ArgumentCaptor<NewNote> note = ArgumentCaptor.forClass(NewNote.class);
        verify(conversations).saveOpening(eq(conversation), eq("오늘은 여기까지 할게요"), any(), eq("limit"), note.capture(), any());
        assertThat(note.getValue().kind()).isEqualTo("record_only");
        assertThat(note.getValue().sourceRevision()).as("닫는 저장이 만들 revision").isEqualTo(3);
        assertThat(turn.status()).isEqualTo("closed");
    }

    Loaded openConversation(CoachSessionSnapshot session) {
        Loaded loaded = new Loaded(practice, conversation, "conversing", session);
        when(conversations.loadByConversation(user, conversation)).thenReturn(loaded);
        return loaded;
    }

    @Test void aReplySavedAfterAnotherDeviceMovedTheRevisionIsAConflict() {
        CoachSessionSnapshot open = session("open", "three_layers_v1", loopState(), "첫 질문");
        openConversation(open);
        when(coach.turn(any(), eq("붙잡고 싶었어"), eq(conversation), isNull())).thenReturn(result(open, "그 마음이군요.", "open", null));
        when(conversations.appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(null);
        assertThatThrownBy(() -> service(listener).reply(user, conversation, UUID.randomUUID(), "붙잡고 싶었어", 2L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(409))
                .hasMessage("conversation_conflict");
    }

    /** 답을 만드는 동안 같은 대화에 다른 답이 오면 모델을 부르지 않는다. 이미 저장된 요청의 재전송은 그 결과를 받고, 끝난 뒤에는 다시 답할 수 있다. */
    @Test void aConversationMakesOneReplyAtATime() {
        CoachSessionSnapshot open = session("open", "three_layers_v1", loopState(), "첫 질문");
        openConversation(open);
        UUID saved = UUID.randomUUID();
        when(conversations.findReplay(eq(conversation), eq(saved), anyString()))
                .thenReturn(new ConversationRepository.Replay(false, "먼저 저장된 말", "open", null, 2, 1));
        ConversationService service = service(listener);
        List<String> during = new ArrayList<>();
        when(coach.turn(any(), eq("붙잡고 싶었어"), eq(conversation), isNull())).thenAnswer(call -> {
            assertThatThrownBy(() -> service.reply(user, conversation, UUID.randomUUID(), "다른 답", null))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(409))
                    .hasMessage("conversation_conflict");
            during.add(service.reply(user, conversation, saved, "앞서 보낸 답", null).coachMessage());
            return result(open, "그 마음이군요.", "open", null);
        });
        when(conversations.appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(new Saved(3, "open", null, 2));

        service.reply(user, conversation, UUID.randomUUID(), "붙잡고 싶었어", null);
        assertThat(during).containsExactly("먼저 저장된 말");
        verify(coach).turn(any(), any(), any(), any());

        service.reply(user, conversation, UUID.randomUUID(), "붙잡고 싶었어", null);
        assertThat(during).as("앞선 답이 끝나면 다음 답을 받는다").hasSize(2);
    }

    /** 연습 루프 전에 시작한 대화는 읽기만 한다. 마이그레이션이 닫지만, 배포가 겹치는 동안 옛 서버가 연 것이 남을 수 있다. */
    @Test void aConversationFromBeforeThePracticeLoopIsReadableButTakesNoReply() {
        openConversation(session("open", "legacy", null, "옛 첫 질문"));
        assertThatThrownBy(() -> service(listener).reply(user, conversation, UUID.randomUUID(), "붙잡고 싶었어", 2L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(409))
                .hasMessage("conversation_closed");
        verify(coach, never()).turn(any(), any(), any(), any());
    }

    @Test void aStreamedClosingReplyFallsBackToTheSessionsCloseReason() {
        CoachSessionSnapshot open = session("open", "three_layers_v1", loopState(), "첫 질문");
        openConversation(open);
        CoachSessionSnapshot after = new CoachSessionSnapshot(open.sessionId(), practice, user, null, "", "", "", 8000, "그 외",
                "그 외", "", "closed", "actor_finished", open.turns(), PriorContext.EMPTY, "three_layers_v1", 3, null, null);
        when(coach.turn(any(), eq("그만할게"), eq(conversation), eq(stream))).thenReturn(result(after, "고마워요.", "complete", null));
        when(conversations.appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(new Saved(3, "closed", "user_ended", 2));
        var turn = service(null).reply(user, conversation, UUID.randomUUID(), "그만할게", null, stream);
        assertThat(streamed).containsExactly("begin");
        verify(conversations).appendTurn(eq(conversation), eq(2L), any(), anyString(), eq("그만할게"), eq("고마워요."), any(),
                eq("closed"), eq("user_ended"), any(), any());
        assertThat(turn.closeReason()).isEqualTo("user_ended");
        assertThat(turn.replyLimit()).isEqualTo(ReplyBudget.THREE_LAYERS);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void missingEndReasonStaysANormalCompletion(String reason) {
        CoachSessionSnapshot open = session("open", "three_layers_v1", loopState(), "첫 질문");
        openConversation(open);
        when(coach.turn(any(), anyString(), eq(conversation), isNull())).thenReturn(result(open, "정리할게요.", "complete", reason));
        when(conversations.appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(new Saved(3, "closed", "exhausted", 2));
        service(listener).reply(user, conversation, UUID.randomUUID(), "정리해줘", 2L);
        verify(conversations).appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), eq("closed"), eq("exhausted"), any(), any());
        verify(listener).onConversationClosed(user, practice);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unexpected_reason"})
    void unrecognizedEndReasonsRemainDistinguishable(String reason) {
        CoachSessionSnapshot open = session("open", "three_layers_v1", loopState(), "첫 질문");
        openConversation(open);
        when(coach.turn(any(), anyString(), eq(conversation), isNull())).thenReturn(result(open, "정리할게요.", "complete", reason));
        when(conversations.appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(new Saved(3, "closed", "unknown", 2));
        service(listener).reply(user, conversation, UUID.randomUUID(), "정리해줘", 2L);
        verify(conversations).appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), eq("closed"), eq("unknown"), any(), any());
        verify(listener).onConversationClosed(user, practice);
    }

    @ParameterizedTest
    @CsvSource({"actor_finished,user_ended", "turn_budget,limit", "exhausted,exhausted", "limit,limit",
            "user_ended,user_ended", "system_failure,system_failure", "purpose_closed,purpose_closed",
            "input_rejected,input_rejected", "unknown,unknown"})
    void knownEndReasonsKeepTheirStorageMeaning(String reason, String stored) {
        CoachSessionSnapshot open = session("open", "three_layers_v1", loopState(), "첫 질문");
        openConversation(open);
        when(coach.turn(any(), anyString(), eq(conversation), isNull())).thenReturn(result(open, "정리할게요.", "complete", reason));
        when(conversations.appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(new Saved(3, "closed", stored, 2));
        service(listener).reply(user, conversation, UUID.randomUUID(), "정리해줘", 2L);
        verify(conversations).appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), eq("closed"), eq(stored), any(), any());
    }

    @Test void theDisplayedLimitDropsToTheNextReplyOnlyWhileAnOpenLoopIsAboutToClose() {
        ObjectNode closingState = StructuredJson.MAPPER.createObjectNode();
        closingState.putObject(DirectVideoPracticeLoop.STATE_KEY).putArray("statuses").add("다음에 닫기: 예");
        assertThat(ConversationService.displayLimit(session("open", "three_layers_v1", closingState), 5)).isEqualTo(6);
        assertThat(ConversationService.displayLimit(session("closed", "three_layers_v1", closingState), 5))
                .isEqualTo(ReplyBudget.THREE_LAYERS);
        assertThat(ConversationService.displayLimit(session("open", "three_layers_v1", null), 5))
                .isEqualTo(ReplyBudget.THREE_LAYERS);
        ObjectNode noStatuses = StructuredJson.MAPPER.createObjectNode();
        noStatuses.putObject(DirectVideoPracticeLoop.STATE_KEY).putArray("statuses");
        assertThat(ConversationService.displayLimit(session("open", "three_layers_v1", noStatuses), 5))
                .isEqualTo(ReplyBudget.THREE_LAYERS);
        ObjectNode continuing = StructuredJson.MAPPER.createObjectNode();
        continuing.putObject(DirectVideoPracticeLoop.STATE_KEY).putArray("statuses").add("다음에 닫기: 아니오");
        assertThat(ConversationService.displayLimit(session("open", "three_layers_v1", continuing), 5))
                .isEqualTo(ReplyBudget.THREE_LAYERS);
    }

    @Test void anAnswerWithCharactersOutsideTheAllowedRangeIsRejected() {
        // 10/27 운영: 글자마다 결합 기호를 쌓은 글. 저장도, 코치 호출도 하지 않는다.
        assertThatThrownBy(() -> service(listener).reply(user, conversation, UUID.randomUUID(), "Z\u0325\u031c\u0318algo", 2L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(400))
                .hasMessage("unreadable_text");
        verifyNoInteractions(coach, conversations);
    }

    @Test void readingAMissingConversationOrNoteIsNotFound() {
        assertThatThrownBy(() -> service(listener).conversation(user, conversation)).hasMessage("conversation_not_found");
        assertThatThrownBy(() -> service(listener).note(user, practice)).hasMessage("note_not_found");
        assertThatThrownBy(() -> service(listener).start(user, practice, UUID.randomUUID())).hasMessage("practice_not_found");
    }

    // --- SOMA-780: 첫 질문 미리 쓰기 ---

    @Test void thePrewriteOpensTheConversationAndTheAppsStartReceivesTheSavedQuestion() {
        CoachSessionSnapshot empty = session("open", "three_layers_v1", null);
        CoachSessionSnapshot saved = session("open", "three_layers_v1", loopState(), "미리 쓴 첫 질문");
        when(conversations.loadByPractice(user, practice))
                .thenReturn(new Loaded(practice, null, "conversing", empty))
                .thenReturn(new Loaded(practice, null, "conversing", empty))
                .thenReturn(new Loaded(practice, conversation, "conversing", saved));
        when(conversations.open(eq(practice), eq(ConversationService.prewriteRequest(practice)), any())).thenReturn(conversation);
        when(conversations.loadByConversation(user, conversation))
                .thenReturn(new Loaded(practice, conversation, "conversing", empty))
                .thenReturn(new Loaded(practice, conversation, "conversing", saved));
        when(coach.turn(any(), isNull(), eq(conversation), isNull())).thenReturn(result(empty, "미리 쓴 첫 질문", "open", null));
        var service = service(listener);

        service.prewriteStart(user, practice);
        var turn = service.start(user, practice, UUID.randomUUID(), stream);

        assertThat(turn.coachMessage()).isEqualTo("미리 쓴 첫 질문");
        verify(coach, org.mockito.Mockito.times(1)).turn(any(), isNull(), eq(conversation), isNull());
        verify(conversations).saveOpening(eq(conversation), eq("미리 쓴 첫 질문"), any(), isNull(), any(), any());
        assertThat(streamed).as("저장된 첫 질문은 조각 없이 끝에 한 번에 간다").isEmpty();
        assertThat(ConversationService.prewriteRequest(practice)).isEqualTo(ConversationService.prewriteRequest(practice));
    }

    @Test void anAppStartWhileThePrewriteIsWritingWaitsForItInsteadOfWritingAgain() throws Exception {
        CoachSessionSnapshot empty = session("open", "three_layers_v1", null);
        CoachSessionSnapshot saved = session("open", "three_layers_v1", loopState(), "미리 쓴 첫 질문");
        var writing = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var savedYet = new java.util.concurrent.atomic.AtomicBoolean(false);
        when(conversations.loadByPractice(user, practice)).thenAnswer(call -> savedYet.get()
                ? new Loaded(practice, conversation, "conversing", saved) : new Loaded(practice, null, "conversing", empty));
        when(conversations.open(eq(practice), any(), any())).thenReturn(conversation);
        when(conversations.loadByConversation(user, conversation)).thenAnswer(call -> savedYet.get()
                ? new Loaded(practice, conversation, "conversing", saved) : new Loaded(practice, conversation, "conversing", empty));
        when(coach.turn(any(), isNull(), eq(conversation), isNull())).thenAnswer(call -> {
            writing.countDown();
            assertThat(release.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            return result(empty, "미리 쓴 첫 질문", "open", null);
        });
        org.mockito.Mockito.doAnswer(call -> {
            savedYet.set(true);
            return null;
        }).when(conversations).saveOpening(any(), any(), any(), any(), any(), any());
        var service = service(listener);

        var prewrite = java.util.concurrent.CompletableFuture.runAsync(() -> service.prewriteStart(user, practice));
        assertThat(writing.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        var app = java.util.concurrent.CompletableFuture.supplyAsync(() -> service.start(user, practice, UUID.randomUUID(), stream));
        Thread.sleep(200);
        assertThat(app).as("앱의 시작은 미리 쓰기가 끝나길 기다린다").isNotDone();
        release.countDown();

        assertThat(app.get(5, java.util.concurrent.TimeUnit.SECONDS).coachMessage()).isEqualTo("미리 쓴 첫 질문");
        prewrite.get(5, java.util.concurrent.TimeUnit.SECONDS);
        verify(coach, org.mockito.Mockito.times(1)).turn(any(), isNull(), eq(conversation), isNull());
        assertThat(streamed).as("기다리는 동안 연결을 먼저 연다").containsExactly("begin");
    }

    @Test void anAppStartStopsWaitingForAStuckPrewriteAndWritesItself() throws Exception {
        CoachSessionSnapshot empty = session("open", "three_layers_v1", null);
        var release = new java.util.concurrent.CountDownLatch(1);
        var writing = new java.util.concurrent.CountDownLatch(1);
        when(conversations.loadByPractice(user, practice))
                .thenReturn(new Loaded(practice, null, "conversing", empty))
                .thenReturn(new Loaded(practice, null, "conversing", empty))
                .thenReturn(new Loaded(practice, conversation, "conversing", empty));
        when(conversations.open(eq(practice), any(), any())).thenReturn(conversation);
        when(conversations.loadByConversation(user, conversation)).thenReturn(new Loaded(practice, conversation, "conversing", empty));
        when(coach.turn(any(), isNull(), eq(conversation), isNull()))
                .thenAnswer(call -> {
                    writing.countDown();
                    release.await(5, java.util.concurrent.TimeUnit.SECONDS);
                    throw new CoachReplyUnavailable();
                })
                .thenReturn(result(empty, "앱이 쓴 첫 질문", "open", null));
        var service = service(listener).withStartWait(java.time.Duration.ofMillis(100));

        var prewrite = java.util.concurrent.CompletableFuture.runAsync(() -> service.prewriteStart(user, practice));
        assertThat(writing.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        service.start(user, practice, UUID.randomUUID());
        release.countDown();
        prewrite.get(5, java.util.concurrent.TimeUnit.SECONDS);

        verify(conversations).saveOpening(eq(conversation), eq("앱이 쓴 첫 질문"), any(), any(), any(), any());
        assertThat(failures.reports()).as("코치 쪽이 이미 기록한 실패는 다시 기록하지 않는다").isEmpty();
    }

    @Test void anAppStartWritesTheFirstQuestionIntoAnEmptyConversationLeftByAFailedPrewrite() {
        CoachSessionSnapshot empty = session("open", "three_layers_v1", null);
        when(conversations.loadByPractice(user, practice)).thenReturn(new Loaded(practice, conversation, "conversing", empty));
        when(conversations.open(eq(practice), any(), any())).thenReturn(conversation);
        when(conversations.loadByConversation(user, conversation))
                .thenReturn(new Loaded(practice, conversation, "conversing", empty))
                .thenReturn(new Loaded(practice, conversation, "conversing", session("open", "three_layers_v1", loopState(), "새로 쓴 첫 질문")));
        when(coach.turn(any(), isNull(), eq(conversation), eq(stream))).thenReturn(result(empty, "새로 쓴 첫 질문", "open", null));

        var turn = service(listener).start(user, practice, UUID.randomUUID(), stream);

        assertThat(turn.coachMessage()).isEqualTo("새로 쓴 첫 질문");
        verify(coach, org.mockito.Mockito.times(1)).turn(any(), isNull(), eq(conversation), eq(stream));
        verify(conversations).saveOpening(eq(conversation), eq("새로 쓴 첫 질문"), any(), any(), any(), any());
    }

    @Test void anAppStartOnAClosedConversationIsRefusedAndNeverWritesAgain() {
        CoachSessionSnapshot closed = session("closed", "three_layers_v1", loopState(), "첫 질문");
        when(conversations.loadByPractice(user, practice)).thenReturn(new Loaded(practice, conversation, "closed", closed));
        assertThatThrownBy(() -> service(listener).start(user, practice, UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(409));
        verify(coach, never()).turn(any(), any(), any(), any());
    }

    @Test void thePrewriteDoesNothingWhenTheAppAlreadyStartedOrAnalysisIsNotDone() {
        var service = service(listener);
        when(conversations.loadByPractice(user, practice))
                .thenReturn(new Loaded(practice, conversation, "conversing", session("open", "three_layers_v1", null)))
                .thenReturn(new Loaded(practice, null, "analyzing", session("open", "three_layers_v1", null)))
                .thenReturn(null);
        service.prewriteStart(user, practice);
        service.prewriteStart(user, practice);
        service.prewriteStart(user, practice);
        service.prewriteStart(null, practice);
        service.prewriteStart(user, null);
        verify(conversations, never()).open(any(), any(), any());
        verify(coach, never()).turn(any(), any(), any(), any());
    }

    // SOMA-946: 미리 쓰기는 요청 밖에서 돌아 말을 모른다. 회차를 만든 요청의 말로 쓴다.
    @Test void thePrewriteWritesInTheLanguageThePracticeWasCreatedIn() {
        CoachSessionSnapshot empty = session("open", "three_layers_v1", null);
        when(conversations.practiceLanguage(user, practice)).thenReturn("en");
        when(conversations.loadByPractice(user, practice)).thenReturn(new Loaded(practice, null, "conversing", empty));
        when(conversations.open(eq(practice), any(), any())).thenReturn(conversation);
        when(conversations.loadByConversation(user, conversation)).thenReturn(new Loaded(practice, conversation, "conversing", empty));
        var seen = new java.util.concurrent.atomic.AtomicReference<java.util.Locale>();
        when(coach.turn(any(), isNull(), eq(conversation), isNull())).thenAnswer(call -> {
            seen.set(com.acttub.actingapi.platform.web.OutputLanguage.current());
            return result(empty, "What did he want from her?", "open", null);
        });

        service(listener).prewriteStart(user, practice);

        assertThat(seen.get().getLanguage()).as("영어 기기로 만든 회차는 영어로 첫 질문을 쓴다").isEqualTo("en");
        assertThat(com.acttub.actingapi.platform.web.OutputLanguage.isKorean()).as("끝나면 말을 원래대로 되돌린다").isTrue();
        verify(conversations).saveOpening(eq(conversation), eq("What did he want from her?"), any(), any(), any(), any());
    }

    @Test void thePrewriteLeavesAPracticeWithoutAKnownLanguageToTheApp() {
        when(conversations.practiceLanguage(user, practice)).thenReturn(null);
        when(conversations.loadByPractice(user, practice))
                .thenReturn(new Loaded(practice, null, "conversing", session("open", "three_layers_v1", null)));

        service(listener).prewriteStart(user, practice);

        verify(conversations, never()).open(any(), any(), any());
        verify(coach, never()).turn(any(), any(), any(), any());
    }

    @Test void anUnexpectedPrewriteErrorIsReportedAndLeftToTheApp() {
        when(conversations.loadByPractice(user, practice)).thenThrow(new IllegalStateException("db down"));
        service(listener).prewriteStart(user, practice);
        assertThat(failures.reports()).singleElement()
                .satisfies(report -> assertThat(report.context()).isEqualTo("ConversationService.prewriteStart"));
    }

    // SOMA-782 대화 이어하기: 닫힌 대화를 같은 대화로 다시 연다.
    private void closedConversation(String version, ObjectNode state, String... turns) {
        CoachSessionSnapshot closed = session("closed", version, state, turns);
        when(conversations.loadByConversation(user, conversation)).thenReturn(new Loaded(practice, conversation, "closed", closed));
    }

    private static ObjectNode loopState(String... statuses) {
        ObjectNode state = StructuredJson.MAPPER.createObjectNode().put("revision", 2);
        var array = state.putObject("practice_loop").putArray("statuses");
        for (String status : statuses) array.add(status);
        return state;
    }

    @Test void resumingAClosedConversationReopensTheSameOneAndMarksWhereItWasResumed() {
        closedConversation("three_layers_v1", loopState("비추기", "답하기", "끝"), "첫", "답", "둘째", "답2", "정리");
        when(conversations.reopen(eq(conversation), eq(2L), any(), any())).thenReturn(new Saved(3, "open", null, 3));
        var turn = service(listener).resume(user, conversation, 2L);
        var captured = org.mockito.ArgumentCaptor.forClass(JsonNode.class);
        verify(conversations).reopen(eq(conversation), eq(2L), captured.capture(), any());
        assertThat(LenientJson.asLong(captured.getValue().path("revision"))).isEqualTo(3);
        assertThat(LenientJson.asInt(captured.getValue().path("practice_loop").path("resumed_at"))).isEqualTo(3);
        assertThat(captured.getValue().path("practice_loop").path("statuses")).hasSize(3);
        verify(conversations, never()).open(any(), any(), any());
        verify(listener, never()).onConversationClosed(any(), any());
        assertThat(turn.conversationId()).isEqualTo(conversation);
    }

    @Test void resumingAnOpenConversationJustReturnsIt() {
        openConversation(session("open", "three_layers_v1", loopState("비추기"), "첫 질문"));
        var turn = service(listener).resume(user, conversation, null);
        assertThat(turn.status()).isEqualTo("open");
        verify(conversations, never()).reopen(any(), anyLong(), any(), any());
    }

    @Test void resumingRefusesStaleRevisionOldAndNearlyFullConversations() {
        closedConversation("three_layers_v1", loopState("비추기"), "첫", "답", "정리");
        assertThatThrownBy(() -> service(listener).resume(user, conversation, 1L))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(409))
                .hasMessage("conversation_conflict");
        closedConversation("legacy", null, "첫", "답", "정리");
        assertThatThrownBy(() -> service(listener).resume(user, conversation, null)).hasMessage("conversation_not_resumable");
        String[] many = new String[ReplyBudget.THREE_LAYERS * 2];
        java.util.Arrays.fill(many, "말");
        closedConversation("three_layers_v1", loopState("비추기"), many);
        assertThatThrownBy(() -> service(listener).resume(user, conversation, null)).hasMessage("conversation_limit_reached");
        verify(conversations, never()).reopen(any(), anyLong(), any(), any());
    }

    @Test void aReopenThatLostTheRaceIsAConflict() {
        closedConversation("three_layers_v1", loopState("비추기"), "첫", "답", "정리");
        when(conversations.reopen(any(), anyLong(), any(), any())).thenReturn(null);
        assertThatThrownBy(() -> service(listener).resume(user, conversation, null)).hasMessage("conversation_conflict");
    }

    /** @return 답이 대화를 닫을 때 함께 저장하라고 넘긴 노트 */
    NewNote noteSavedWithTheClosingReply(ObjectNode stateAfter, Integer resumedAt, String... turns) {
        if (resumedAt != null) ((ObjectNode) stateAfter.get("practice_loop")).put("resumed_at", resumedAt.intValue());
        CoachSessionSnapshot open = session("open", "three_layers_v1", stateAfter, turns);
        openConversation(open);
        when(coach.turn(any(), eq("그만할게"), eq(conversation), isNull())).thenReturn(result(open, "여기까지.", "complete", "actor_finished"));
        when(conversations.appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(new Saved(3, "closed", "user_ended", 2));
        assertThat(service(listener).reply(user, conversation, UUID.randomUUID(), "그만할게", 2L).status()).isEqualTo("closed");
        ArgumentCaptor<NewNote> note = ArgumentCaptor.forClass(NewNote.class);
        verify(conversations).appendTurn(eq(conversation), eq(2L), any(), anyString(), eq("그만할게"), eq("여기까지."), any(), eq("closed"),
                eq("user_ended"), note.capture(), any());
        return note.getValue();
    }

    @Test void theNoteIsSavedWithTheReplyThatClosesTheConversation() {
        NewNote note = noteSavedWithTheClosingReply(loopState("비추기", "단계: wrap\n할 일: 정리하기\n다음 테이크: 끝을 늦추기"), null, "첫", "급해서요");
        assertThat(note.kind()).isEqualTo("action");
        assertThat(note.nextTake()).isEqualTo("끝을 늦추기");
        assertThat(note.sourceRevision()).isEqualTo(3);
        assertThat(LenientJson.asText(note.summaryQuotes().path(0).path("quote"))).isEqualTo("급해서요");
        verify(listener).onConversationClosed(user, practice);
    }

    @Test void aResumedConversationThatClosesAgainRefreshesTheNoteAndDoesNotScheduleMemoryAgain() {
        NewNote note = noteSavedWithTheClosingReply(loopState("비추기", "단계: wrap\n할 일: 정리하기\n다음 테이크: 끝을 늦추기", "끝"), 3, "첫", "답", "정리");
        assertThat(note.nextTake()).isEqualTo("끝을 늦추기");
        verify(listener, never()).onConversationClosed(any(), any());
    }

    @Test void aResumedConversationWithNothingNewToSayKeepsTheNoteItHas() {
        assertThat(noteSavedWithTheClosingReply(loopState("비추기", "답하기", "끝"), 3, "첫", "답", "정리")).isNull();
        verify(listener, never()).onConversationClosed(any(), any());
    }

    /** 노트를 계산하지 못해도 배우의 답과 닫기는 남는다. */
    @Test void aNoteThatCannotBeComputedIsReportedAndDoesNotLoseTheReply() {
        try (var loop = mockStatic(DirectVideoPracticeLoop.class, CALLS_REAL_METHODS)) {
            loop.when(() -> DirectVideoPracticeLoop.note(any(), anyLong())).thenThrow(new IllegalStateException("broken state"));
            assertThat(noteSavedWithTheClosingReply(loopState("비추기", "답하기"), null, "첫", "답")).isNull();
        }
        assertThat(failures.reports()).singleElement()
                .satisfies(report -> assertThat(report.context().toString()).contains("ConversationService.closingNote"));
        verify(listener).onConversationClosed(user, practice);
    }
}
