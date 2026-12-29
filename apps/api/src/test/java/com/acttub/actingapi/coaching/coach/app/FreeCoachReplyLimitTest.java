package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.app.ConversationRepository.Loaded;
import com.acttub.actingapi.coaching.coach.app.ConversationRepository.Saved;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Kind;
import com.acttub.actingapi.coaching.coach.domain.CoachTurnSnapshot;
import com.acttub.actingapi.integration.llm.StructuredJson;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.support.MutableClock;
import com.acttub.actingapi.support.RecordingFailureReporter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.acttub.actingapi.coaching.coach.domain.ReplyBudget;
import com.acttub.actingapi.coaching.coach.domain.PurposeRouter;

/**
 * 무료 코칭은 배우 답 7번까지(SOMA-1131). 배우 답 7번 = 코치 응답 8번째(시작 응답 포함)에서 닫힌다. 6번째 답부터 정리하고,
 * 7번째 답에 대한 코치 말이 마지막이며 서버가 고정 한 줄을 붙인다. Pro·유예·한도 꺼짐은 지금 그대로(24·9)다.
 */
class FreeCoachReplyLimitTest {
    /** 기본 설정(COACHING_FREE_REPLY_LIMIT=7)의 무료 회원. */
    static final CoachFreeReplies FREE = userId -> 7;
    /** 무료 회원의 코치 응답 상한(시작 포함). */
    static final int FREE_CAP = 8;

    // ---- 경계값 ----

    @Test
    @DisplayName("배우 답 7번이면 코치 응답 상한은 시작을 포함해 8이고, 0 이하·판정 실패는 상한이 없다")
    void sevenActorAnswersMeanEightCoachReplies() {
        UUID user = UUID.randomUUID();
        assertThat(CoachFreeReplies.coachReplyCap(FREE, user)).isEqualTo(FREE_CAP);
        assertThat(CoachFreeReplies.coachReplyCap(userId -> 0, user)).as("env 0 이면 끈다").isZero();
        assertThat(CoachFreeReplies.coachReplyCap(userId -> -1, user)).isZero();
        assertThat(CoachFreeReplies.coachReplyCap(CoachFreeReplies.NONE, user)).isZero();
        assertThat(CoachFreeReplies.coachReplyCap(userId -> { throw new IllegalStateException("billing down"); }, user))
                .as("판정이 깨지면 상한을 걸지 않는다").isZero();
        assertThat(ReplyBudget.threeLayers(FREE_CAP).last()).isEqualTo(FREE_CAP);
        assertThat(ReplyBudget.threeLayers(0).last()).isEqualTo(24);
        assertThat(ReplyBudget.threeLayers(40).last()).as("기본 상한보다 크면 기본 상한").isEqualTo(24);
    }

    // ---- 목적별 코칭(PurposeLoop) ----

    static ObjectNode purposeState(String json) {
        return PurposeLoopTest.state(json);
    }

    @Test
    @DisplayName("목적별 코칭은 무료 7번째 답(코치 응답 8번째)에서 정리하고, Pro 는 9번째 그대로다")
    void purposeLoopWrapsAtTheSeventhFreeAnswer() {
        var reason = purposeState("{\"step\":0}");
        var plain = PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(reason), "감정이 안 따라와요", null, PurposeLoopTest.ANSWERED, 7);
        assertThat(plain.wrap()).as("기본 상한(9) 전에는 정리하지 않는다").isFalse();
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(reason), "감정이 안 따라와요", null, PurposeLoopTest.ANSWERED, 7, ReplyBudget.threeLayers(FREE_CAP)).wrap())
                .isTrue();
        var sixth = PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(reason), "감정이 안 따라와요", null, PurposeLoopTest.ANSWERED, 6, ReplyBudget.threeLayers(FREE_CAP));
        var sixthPlain = PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(reason), "감정이 안 따라와요", null, PurposeLoopTest.ANSWERED, 6);
        assertThat(sixth.wrap()).isEqualTo(sixthPlain.wrap());
        assertThat(sixth.doing()).as("상한 전에는 무료도 같은 단계").isEqualTo(sixthPlain.doing());
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(reason), "그만", null, PurposeLoopTest.kind(Kind.STOP), 7, ReplyBudget.threeLayers(FREE_CAP)).end())
                .as("그만은 정리가 아니라 바로 끝").isTrue();
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(reason), "감정이 안 따라와요", null, PurposeLoopTest.ANSWERED, 7, ReplyBudget.threeLayers(0)).wrap())
                .as("상한 꺼짐은 지금 그대로").isFalse();
    }

    @Test
    @DisplayName("다시 연 목적별 대화도 무료 상한은 처음부터 센다")
    void aResumedPurposeConversationStillCountsTheFreeLimitFromTheStart() {
        var resumed = purposeState("{\"step\":0,\"resumed_at\":5}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(resumed), "감정이 안 따라와요", null, PurposeLoopTest.ANSWERED, 7).wrap())
                .isFalse();
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(resumed), "감정이 안 따라와요", null, PurposeLoopTest.ANSWERED, 7, ReplyBudget.threeLayers(FREE_CAP)).wrap())
                .isTrue();
    }

    // ---- 대화 서비스(응답 상한 표시·고정 한 줄·이어하기) ----

    final ConversationRepository conversations = mock(ConversationRepository.class);
    final Coach coach = mock(Coach.class);
    final ConversationClosedListener listener = mock(ConversationClosedListener.class);
    final MutableClock clock = new MutableClock(Instant.parse("2026-12-02T00:00:00Z"));
    final UUID user = UUID.randomUUID();
    final UUID practice = UUID.randomUUID();
    final UUID conversation = UUID.randomUUID();

    ConversationService service(CoachFreeReplies free) {
        return new ConversationService(conversations, coach, clock, listener, mock(CoachProfile.class),
                mock(CoachMemory.class), new RecordingFailureReporter(), null).withFreeReplies(free);
    }

    /** 코치 응답 {@code coachReplies}번(시작 포함)과 그 사이 배우 답이 있는 대화. */
    CoachSessionSnapshot session(String status, String closeReason, String version, String purpose, JsonNode state, int coachReplies) {
        var turns = new ArrayList<CoachTurnSnapshot>();
        for (int i = 0; i < coachReplies; i++) {
            if (i > 0) turns.add(new CoachTurnSnapshot("actor", "배우 답 " + i));
            turns.add(new CoachTurnSnapshot("ai", "코치 " + i));
        }
        return new CoachSessionSnapshot(UUID.randomUUID(), practice, user, null, "", "", "", 8000, "그 외", "그 외", "",
                status, closeReason, turns, PriorContext.EMPTY, version, 2, state, null, purpose);
    }

    CoachSessionSnapshot loop(String status, String closeReason, int coachReplies) {
        ObjectNode state = StructuredJson.MAPPER.createObjectNode().put("revision", 2);
        state.putObject(DirectVideoPracticeLoop.STATE_KEY).putArray("statuses").add("비추기");
        return session(status, closeReason, "three_layers_v1", null, state, coachReplies);
    }

    void stored(CoachSessionSnapshot session) {
        when(conversations.loadByConversation(user, conversation)).thenReturn(new Loaded(practice, conversation, session.status(), session));
    }

    @Test
    @DisplayName("앱이 받는 응답 상한은 무료면 8 — 7번째 코치 응답 뒤 「다음 답으로 마무리」가 뜬다")
    void theDisplayedLimitIsTheFreeCap() {
        CoachSessionSnapshot open = loop("open", "", 7);
        assertThat(ConversationService.displayLimit(open, 7, FREE_CAP)).isEqualTo(FREE_CAP);
        assertThat(FREE_CAP - 7).as("앱의 nextReplyWraps: 남은 응답 1 이하").isLessThanOrEqualTo(1);
        assertThat(ConversationService.displayLimit(open, 6, FREE_CAP) - 6).as("6번째 응답 뒤에는 아직 예고하지 않는다").isEqualTo(2);
        assertThat(ConversationService.displayLimit(open, 7, 0)).as("Pro·유예·꺼짐은 24").isEqualTo(24);
        assertThat(ConversationService.displayLimit(open, 7)).isEqualTo(24);
        ObjectNode closingState = StructuredJson.MAPPER.createObjectNode();
        closingState.putObject(DirectVideoPracticeLoop.STATE_KEY).putArray("statuses").add("다음에 닫기: 예");
        assertThat(ConversationService.displayLimit(session("open", "", "three_layers_v1", null, closingState, 3), 3, FREE_CAP))
                .as("정리 뒤 예고는 그대로").isEqualTo(4);
        CoachSessionSnapshot purpose = session("open", "", "three_layers_v1", "stuck", null, 3);
        assertThat(ConversationService.displayLimit(purpose, 3, FREE_CAP)).isEqualTo(FREE_CAP);
        assertThat(ConversationService.displayLimit(purpose, 3, 0)).as("목적별 Pro 는 9").isEqualTo(ReplyBudget.PURPOSE);
    }

    @Test
    @DisplayName("대화를 다시 읽을 때(GET)의 상한도 무료면 8, Pro 는 24, 옛 갈래는 8 그대로")
    void theConversationReadLimitFollowsThePlan() {
        assertThat(service(FREE).replyLimit(user)).isEqualTo(FREE_CAP);
        assertThat(service(CoachFreeReplies.NONE).replyLimit(user)).isEqualTo(24);
        assertThat(service(userId -> 0).replyLimit(user)).isEqualTo(24);
    }

    CoachResult closingResult(CoachSessionSnapshot session, String message, String endReason) {
        return new CoachResult(session.withCoachingState(session.experienceVersion(), session.stateRevision(), session.coachingState(),
                "closed", endReason), new CoachReply(message, "complete"));
    }

    @Test
    @DisplayName("무료 7번째 답의 코치 말이 상한으로 닫히면 closeReason limit 이고 서버가 고정 한 줄을 붙여 저장한다")
    void theFreeClosingReplyGetsTheFixedLine() {
        CoachSessionSnapshot open = loop("open", "", 7);
        stored(open);
        when(coach.turn(any(), eq("해 볼게요"), eq(conversation), isNull())).thenReturn(closingResult(open, "좋아요. 다음 테이크에서는 끝 대사만 상대를 보고 해 봐요.", "turn_budget"));
        when(conversations.appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(new Saved(3, "closed", "limit", FREE_CAP));
        var turn = service(FREE).reply(user, conversation, UUID.randomUUID(), "해 볼게요", 2L);
        String expected = "좋아요. 다음 테이크에서는 끝 대사만 상대를 보고 해 봐요.\n" + ConversationService.FREE_LIMIT_NOTE;
        verify(conversations).appendTurn(eq(conversation), eq(2L), any(), anyString(), eq("해 볼게요"), eq(expected), any(),
                eq("closed"), eq("limit"), any(), any());
        assertThat(turn.coachMessage()).isEqualTo(expected);
        assertThat(ConversationService.FREE_LIMIT_NOTE).isEqualTo("무료 코칭은 여기까지예요. Pro는 끝까지 이어서 코칭받을 수 있어요.");
        assertThat(turn.closeReason()).isEqualTo("limit");
        assertThat(turn.replyLimit()).isEqualTo(FREE_CAP);
        // 닫을지 정하는 코치와 한 줄을 붙이는 서비스가 같은 상한을 본다.
        verify(coach).turn(argThat(asked -> asked.freeReplyCap() == FREE_CAP), eq("해 볼게요"), eq(conversation), isNull());
    }

    @Test
    @DisplayName("영어로 답한 대화의 고정 한 줄은 영어다")
    void theFixedLineFollowsTheLanguageOfTheReply() {
        CoachSessionSnapshot open = loop("open", "", 7);
        stored(open);
        when(coach.turn(any(), anyString(), eq(conversation), isNull())).thenReturn(closingResult(open, "Next take, you could try holding her back.", "turn_budget"));
        when(conversations.appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(new Saved(3, "closed", "limit", FREE_CAP));
        var turn = service(FREE).reply(user, conversation, UUID.randomUUID(), "I will try to hold her back this time", 2L);
        assertThat(turn.coachMessage()).isEqualTo("Next take, you could try holding her back.\n"
                + "That's the end of free coaching. With Pro, you can keep going to the end.");
    }

    @Test
    @DisplayName("Pro 가 24번째에서 상한으로 닫히거나, 무료가 그만으로 닫히면 고정 한 줄을 붙이지 않는다")
    void otherClosingsKeepTheCoachMessage() {
        CoachSessionSnapshot proOpen = loop("open", "", 23);
        stored(proOpen);
        when(coach.turn(any(), eq("네"), eq(conversation), isNull())).thenReturn(closingResult(proOpen, "오늘은 여기까지 해요.", "turn_budget"));
        when(conversations.appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(new Saved(3, "closed", "limit", 24));
        service(CoachFreeReplies.NONE).reply(user, conversation, UUID.randomUUID(), "네", 2L);
        verify(conversations).appendTurn(any(), anyLong(), any(), anyString(), eq("네"), eq("오늘은 여기까지 해요."), any(),
                eq("closed"), eq("limit"), any(), any());

        CoachSessionSnapshot freeOpen = loop("open", "", 4);
        stored(freeOpen);
        when(coach.turn(any(), eq("그만"), eq(conversation), isNull())).thenReturn(closingResult(freeOpen, "오늘은 여기까지 해요.", "actor_finished"));
        when(conversations.appendTurn(any(), anyLong(), any(), anyString(), anyString(), anyString(), any(), anyString(), any(), any(), any()))
                .thenReturn(new Saved(3, "closed", "user_ended", 5));
        service(FREE).reply(user, conversation, UUID.randomUUID(), "그만", 2L);
        verify(conversations).appendTurn(any(), anyLong(), any(), anyString(), eq("그만"), eq("오늘은 여기까지 해요."), any(),
                eq("closed"), eq("user_ended"), any(), any());
    }

    @Test
    @DisplayName("무료 상한으로 닫힌 대화의 이어하기는 409 conversation_limit_reached, Pro 는 지금처럼 다시 연다")
    void resumingAFreeLimitedConversationIsBlocked() {
        stored(loop("closed", "limit", FREE_CAP));
        assertThatThrownBy(() -> service(FREE).resume(user, conversation, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(409))
                .hasMessage("conversation_limit_reached");
        stored(loop("closed", "limit", 3));
        assertThatThrownBy(() -> service(FREE).resume(user, conversation, null))
                .as("상한 사유로 닫혔으면 응답 수와 관계없이 막는다").hasMessage("conversation_limit_reached");
        stored(loop("closed", "exhausted", 6));
        assertThatThrownBy(() -> service(FREE).resume(user, conversation, null))
                .as("무료 상한에 가까우면(8 - 2) 막는다").hasMessage("conversation_limit_reached");
        verify(conversations, never()).reopen(any(), anyLong(), any(), any());

        stored(loop("closed", "exhausted", FREE_CAP));
        when(conversations.reopen(eq(conversation), eq(2L), any(), any())).thenReturn(new Saved(3, "open", null, FREE_CAP));
        service(CoachFreeReplies.NONE).resume(user, conversation, null);
        verify(conversations).reopen(eq(conversation), eq(2L), any(), any());
    }

    @Test
    @DisplayName("무료 상한 전에 스스로 닫힌 짧은 대화는 이어 갈 수 있다")
    void aShortFreeConversationCanStillResume() {
        stored(loop("closed", "exhausted", 3));
        when(conversations.reopen(eq(conversation), eq(2L), any(), any())).thenReturn(new Saved(3, "open", null, 3));
        service(FREE).resume(user, conversation, null);
        verify(conversations).reopen(eq(conversation), eq(2L), any(), any());
    }

    // ---- 자리마다 경계값(SOMA-1201) ----
    // 상한을 쓰는 셈이 자리마다 다르다(지금까지 응답 수 ≥ 상한 − 1, 응답 번호 ≥ 상한 − 1, ≥ 상한 − 2, 목적별 9). 자리마다 경계 양쪽을 본다.
    // 연습 루프 라우터 자리는 coach domain 의 같은 이름 시험에 있다.

    @Test
    @DisplayName("대화를 다시 읽을 때의 상한: 무료 상한은 배우 답 + 1이고, 기본 상한(24)보다 작을 때만 줄인다")
    void theReadLimitIsLoweredOnlyBelowTheStandardLimit() {
        assertThat(service(userId -> 1).replyLimit(user)).isEqualTo(2);
        assertThat(service(userId -> 22).replyLimit(user)).isEqualTo(23);
        assertThat(service(userId -> 23).replyLimit(user)).isEqualTo(24);
        assertThat(service(userId -> 24).replyLimit(user)).isEqualTo(24);
    }

    @Test
    @DisplayName("목적별 코칭: 응답 8번 뒤(9번째)에 정리하고, 무료 상한은 9보다 작을 때만 처음부터 세며, 기본 상한은 다시 연 시점부터 센다")
    void thePurposeLoopWrapsAtNineOrAtAFreeCapBelowIt() {
        var plain = purposeState("{\"step\":0}");
        assertThat(purposeWraps(plain, 7, 0)).isFalse();
        assertThat(purposeWraps(plain, 8, 0)).isTrue();
        assertThat(purposeWraps(plain, 6, FREE_CAP)).isFalse();
        assertThat(purposeWraps(plain, 7, FREE_CAP)).isTrue();
        assertThat(purposeWraps(plain, 7, 9)).as("무료 상한이 9면 기본 상한과 같다").isFalse();
        assertThat(purposeWraps(plain, 8, 9)).isTrue();
        var resumed = purposeState("{\"step\":0,\"resumed_at\":5}");
        assertThat(purposeWraps(resumed, 12, 0)).isFalse();
        assertThat(purposeWraps(resumed, 13, 0)).isTrue();
        assertThat(purposeWraps(resumed, 6, FREE_CAP)).isFalse();
        assertThat(purposeWraps(resumed, 7, FREE_CAP)).isTrue();
        assertThat(purposeWraps(resumed, 8, 9)).as("무료 상한이 9면 기본 상한처럼 다시 연 시점부터 센다").isFalse();
    }

    static boolean purposeWraps(ObjectNode state, int replies, int freeCap) {
        return PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(state), "감정이 안 따라와요", null, PurposeLoopTest.ANSWERED, replies, ReplyBudget.threeLayers(freeCap)).wrap();
    }

    @Test
    @DisplayName("이어하기: 상한까지 두 번이 안 남으면 막는다 — Pro 는 응답 22번부터, 무료는 6번부터. Pro 는 상한 사유로 닫혀도 연다")
    void resumingIsBlockedTwoRepliesBeforeTheLimit() {
        when(conversations.reopen(eq(conversation), eq(2L), any(), any())).thenReturn(new Saved(3, "open", null, 3));
        assertResumable(CoachFreeReplies.NONE, loop("closed", "exhausted", 21));
        assertResumeBlocked(CoachFreeReplies.NONE, loop("closed", "exhausted", 22));
        assertResumable(FREE, loop("closed", "exhausted", 5));
        assertResumeBlocked(FREE, loop("closed", "exhausted", 6));
        assertResumable(CoachFreeReplies.NONE, loop("closed", "limit", 3));
        assertResumeBlocked(FREE, loop("closed", "limit", 3));
    }

    void assertResumable(CoachFreeReplies free, CoachSessionSnapshot closed) {
        stored(closed);
        assertThatCode(() -> service(free).resume(user, conversation, null)).doesNotThrowAnyException();
    }

    void assertResumeBlocked(CoachFreeReplies free, CoachSessionSnapshot closed) {
        stored(closed);
        assertThatThrownBy(() -> service(free).resume(user, conversation, null)).hasMessage("conversation_limit_reached");
    }

    @Test
    @DisplayName("화면 상한: 목적별은 9 + 다시 연 시점(상한 안에서), 정리 뒤 연습 루프는 코치 응답 수 + 1(상한 안에서)")
    void theDisplayedLimitAtEachKindOfConversation() {
        assertThat(ConversationService.displayLimit(session("open", "", "three_layers_v1", "stuck", purposeState("{\"step\":0}"), 3), 3, 0))
                .isEqualTo(9);
        var resumedAt3 = session("open", "", "three_layers_v1", "stuck", purposeState("{\"step\":0,\"resumed_at\":3}"), 3);
        assertThat(ConversationService.displayLimit(resumedAt3, 3, 0)).isEqualTo(12);
        assertThat(ConversationService.displayLimit(resumedAt3, 3, FREE_CAP)).isEqualTo(FREE_CAP);
        var resumedAt20 = session("open", "", "three_layers_v1", "stuck", purposeState("{\"step\":0,\"resumed_at\":20}"), 3);
        assertThat(ConversationService.displayLimit(resumedAt20, 3, 0)).as("상한 24를 넘지 않는다").isEqualTo(24);

        ObjectNode closingState = StructuredJson.MAPPER.createObjectNode();
        closingState.putObject(DirectVideoPracticeLoop.STATE_KEY).putArray("statuses").add("다음에 닫기: 예");
        assertThat(ConversationService.displayLimit(session("open", "", "three_layers_v1", null, closingState, 22), 22, 0)).isEqualTo(23);
        assertThat(ConversationService.displayLimit(session("open", "", "three_layers_v1", null, closingState, 23), 23, 0)).isEqualTo(24);
        assertThat(ConversationService.displayLimit(session("open", "", "three_layers_v1", null, closingState, 24), 24, 0)).isEqualTo(24);
        assertThat(ConversationService.displayLimit(session("open", "", "three_layers_v1", null, closingState, 7), 7, FREE_CAP)).isEqualTo(FREE_CAP);
        assertThat(ConversationService.displayLimit(session("open", "", "three_layers_v1", null, closingState, 8), 8, FREE_CAP)).isEqualTo(FREE_CAP);
    }
}
