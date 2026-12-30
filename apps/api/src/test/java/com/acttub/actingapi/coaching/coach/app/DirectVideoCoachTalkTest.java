package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.integration.llm.StructuredJson;
import com.acttub.actingapi.integration.observation.DirectVideoModel;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.support.RecordingFailureReporter;
import com.acttub.actingapi.support.RecordingLlmTelemetry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import com.acttub.actingapi.coaching.coach.domain.PurposeRouter;

/** 영상 없이 말로 하는 코칭(SOMA-745)이 실제 턴에서 타는 길: 영상 없이 모델 부르기, 목적별 첫 질문, 단계, 지어낸 대사 떼기. */
class DirectVideoCoachTalkTest {
    final DirectVideoModel model = mock(DirectVideoModel.class);
    final CoachVideoSource videos = mock(CoachVideoSource.class);
    final ObjectStorage storage = mock(ObjectStorage.class);

    static final String CONCERN_OPENING = """
            <설계>
            입력: 영상 없음 (말로 하는 코칭)
            장면: 없음
            대사 시간: 없음
            </설계>
            <코치>
            요즘 연기하면서 어떤 고민이 있어요?
            </코치>
            <보기>
            오디션이 걱정돼요
            혼자 연습이 막막해요
            연기가 늘지 않아요
            </보기>""";

    DirectVideoCoachTalkTest() {
        when(model.model()).thenReturn("gemini-3-flash-preview");
        when(model.classify(anyList(), anyString(), anyList())).thenReturn("{\"signals\":[\"answered\"]}");
    }

    DirectVideoCoach coach() {
        // 연습 루프 스위치가 꺼져 있어도 말로 하는 회차는 목적별 코칭을 탄다.
        return TestDirectVideoCoach.of(model, videos, storage, new RecordingFailureReporter(), new RecordingLlmTelemetry()).build();
    }

    /** 지난 연습이 있어 첫 응답도 모델이 쓰는 배우. */
    static CoachSessionSnapshot fresh(String purpose) {
        return newcomer(purpose).withPrior(new PriorContext(java.util.Map.of("goal", "오디션 합격"), null, true, List.of(), List.of()));
    }

    static CoachSessionSnapshot newcomer(String purpose) {
        return new CoachSessionSnapshot(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                StructuredJson.MAPPER.createObjectNode(), "", "", "", 0, "그 외", "그 외", null, "open", "", List.of(),
                PriorContext.EMPTY, "legacy", 0, null, null, PurposeRouter.TALK_PREFIX + purpose).withCoachingState("three_layers_v1", 0, null, "open", "");
    }

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<DirectVideoModel.Message>> histories() {
        return ArgumentCaptor.forClass((Class<List<DirectVideoModel.Message>>) (Class<?>) List.class);
    }

    @Test void theOpeningNeverTouchesAVideoAndAsksTheConcernQuestion() {
        when(model.reply(isNull(), anyList(), anyString())).thenReturn(CONCERN_OPENING);
        var result = coach().turn(fresh("concern"), null, UUID.randomUUID(), null);

        assertThat(result.reply().message()).isEqualTo("요즘 연기하면서 어떤 고민이 있어요?");
        verifyNoInteractions(videos, storage);
        verify(model, never()).upload(any(), anyString(), any(), any());
        var prompts = ArgumentCaptor.forClass(String.class);
        var history = histories();
        verify(model).reply(isNull(), history.capture(), prompts.capture());
        assertThat(prompts.getValue()).contains("[영상 없이 말로 하는 코칭]", "[이번 첫 응답: 고민 상담 · 영상 없이]");
        assertThat(history.getValue()).as("모델은 빈 대화를 받지 않는다 — 시작 한 줄이 맨 앞에 있다").hasSize(1);
        assertThat(history.getValue().getFirst().role()).isEqualTo("user");
        assertThat(history.getValue().getFirst().text()).contains("영상 없이", "고민 상담");
        var view = PurposeLoop.view(PurposeRouter.TALK_PREFIX + "concern", result.session().coachingState());
        assertThat(view.purpose()).isEqualTo("concern");
        assertThat(view.step()).isEqualTo("concern");
        assertThat(view.choices()).extracting(PurposeView.Choice::label)
                .containsExactly("오디션이 걱정돼요", "혼자 연습이 막막해요", "연기가 늘지 않아요", "잘 모르겠어요");
        assertThat(result.session().status()).isEqualTo("open");
    }

    @Test void theFirstQuestionToANewcomerIsSentWithoutWaitingForTheModel() {
        for (String purpose : List.of("stuck", "character", "concern")) {
            var result = coach().turn(newcomer(purpose), null, UUID.randomUUID(), null);
            assertThat(result.reply().status()).isEqualTo("continue");
            assertThat(result.reply().message()).endsWith(purpose.equals("character") ? "좋아요." : "?");
            assertThat(PurposeLoop.view(PurposeRouter.TALK_PREFIX + purpose, result.session().coachingState()).choices()).as(purpose).hasSize(4);
            assertThat(PurposeLoop.history(result.session().coachingState()).questions()).isEqualTo(1);
        }
        verifyNoInteractions(model, videos, storage);
    }

    @Test void aNoVideoOpeningIsNeverCutAsNotActingOrTooShort() {
        when(model.reply(isNull(), anyList(), anyString())).thenReturn("""
                <설계>
                영상: 연기 아님: 영상이 없다
                </설계>
                <코치>
                어떤 게 막혔어요?
                </코치>""");
        var result = coach().turn(fresh("stuck"), null, UUID.randomUUID(), null);
        assertThat(result.reply().message()).isEqualTo("어떤 게 막혔어요?");
        assertThat(result.session().status()).isEqualTo("open");
    }

    @Test void theSecondReplyUsesTheTalkStepAndTheTalkTurnPrompt() {
        when(model.reply(isNull(), anyList(), anyString())).thenReturn(CONCERN_OPENING,
                "그 마음이면 연습이 무겁겠어요. 언제 제일 긴장돼요?\n<보기>\n심사위원 앞에서요\n대사 직전에요\n연기 중간에요\n</보기>");
        var opened = coach().turn(fresh("concern"), null, UUID.randomUUID(), null);
        var result = coach().turn(opened.session(), "오디션만 가면 너무 긴장해요", UUID.randomUUID(), null);

        assertThat(result.reply().message()).isEqualTo("그 마음이면 연습이 무겁겠어요. 언제 제일 긴장돼요?");
        var prompts = ArgumentCaptor.forClass(String.class);
        verify(model, org.mockito.Mockito.times(2)).reply(isNull(), anyList(), prompts.capture());
        assertThat(prompts.getValue()).contains("[영상 없이 말로 하는 코칭]", "[고민 상담의 길 · 영상 없이]",
                "할 일: 해 볼 일 하나 주고 무엇이 필요한지 묻기", "배우가 「어떤 고민인지」 질문에 한 답: 오디션만 가면 너무 긴장해요");
        assertThat(PurposeLoop.view(PurposeRouter.TALK_PREFIX + "concern", result.session().coachingState()).step()).isEqualTo("need");
        verifyNoInteractions(videos, storage);
    }

    @Test void stoppingATalkSessionClosesWithTheTalkLineInsteadOfANewTake() {
        when(model.reply(isNull(), anyList(), anyString())).thenReturn(CONCERN_OPENING);
        var opened = coach().turn(fresh("concern"), null, UUID.randomUUID(), null);
        org.mockito.Mockito.clearInvocations(model);
        var done = coach().turn(opened.session(), "그만", UUID.randomUUID(), null);

        assertThat(done.reply().message()).isEqualTo("오늘은 여기까지 해요. 다음에 또 이야기해요.");
        assertThat(done.session().closeReason()).isEqualTo("actor_finished");
        verify(model, never()).reply(any(), anyList(), anyString());
        verifyNoInteractions(videos, storage);
    }

    @Test void theFixedClosingDependsOnWhetherTheSessionHasAVideo() {
        assertThat(DirectVideoCoach.fixedClosing(java.util.Locale.KOREAN, true)).isEqualTo("오늘은 여기까지 해요. 다음에 또 이야기해요.");
        assertThat(DirectVideoCoach.fixedClosing(java.util.Locale.ENGLISH, true)).isEqualTo("That's it for today. Let's talk again next time.");
        assertThat(DirectVideoCoach.fixedClosing(null, true)).isEqualTo("오늘은 여기까지 해요. 다음에 또 이야기해요.");
        assertThat(DirectVideoCoach.fixedClosing(java.util.Locale.KOREAN, false)).isEqualTo("오늘은 여기까지 해요. 새 테이크를 올리면 이어서 해요.");
        assertThat(DirectVideoCoach.fixedClosing(java.util.Locale.ENGLISH, false))
                .isEqualTo("That's it for today. Upload a new take and we'll pick up from here.");
    }

    @Test void aLineTheActorNeverWroteIsDroppedFromTheReply() {
        when(model.reply(isNull(), anyList(), anyString())).thenReturn("""
                <설계>
                입력: 영상 없음 (말로 하는 코칭)
                장면: 모름 | 모름 | 모름
                대사 시간: 없음
                </설계>
                <코치>
                연습하는 인물은 어떤 사람이라고 봤어요?
                </코치>""");
        var opened = coach().turn(fresh("character"), null, UUID.randomUUID(), null);
        when(model.reply(isNull(), anyList(), anyString())).thenReturn(
                "지안은 동훈에게만은 사람으로 보이고 싶어 해요.\n\"고마워요\"에서 고마움을 누르며 말해 봐도 좋아요.");
        var state = (tools.jackson.databind.node.ObjectNode) opened.session().coachingState();
        ((tools.jackson.databind.node.ObjectNode) state.path(PurposeLoop.STATE_KEY)).put("step", 2);
        var result = coach().turn(opened.session(), "동훈이 자길 사람으로 봐 줬으면 해요", UUID.randomUUID(), null);
        assertThat(result.reply().message()).isEqualTo("지안은 동훈에게만은 사람으로 보이고 싶어 해요.");
    }

    /** SOMA-1291 S2: 「혼자 연습하는 게 막막해요」 → 해 볼 일 하나 + 질문, 「아직 대본이 없어요」 → 더 묻지 않고 연습용 대사로 정리. */
    @Test void noScriptGetsPracticeLinesInsteadOfAnotherQuestion() {
        String need = "그 마음이면 연습이 더 무겁겠어요. 오늘은 좋아하는 장면 대사 두 줄만 소리 내 읽어 봐도 좋아요. 연습하는 대본이 있어요?"
                + "\n<보기>\n아직 대본이 없어요\n대본은 있어요\n뭘 골라야 할지 몰라요\n</보기>";
        String wrap = "연습용으로 이 두 줄 써 봐요. \"왜 이제 와?\" \"기다렸잖아.\"\n상대가 미안해하게 따지듯 말해 봐도 좋아요."
                + "\n<다음 테이크>상대가 미안해하게 따지듯 말해 봐도 좋아요</다음 테이크>";
        when(model.reply(isNull(), anyList(), anyString())).thenReturn(CONCERN_OPENING, need, wrap);
        var opened = coach().turn(fresh("concern"), null, UUID.randomUUID(), null);
        var asked = coach().turn(opened.session(), "혼자 연습하는 게 막막해요", UUID.randomUUID(), null);
        assertThat(asked.reply().message()).as("둘째 응답은 해 볼 일을 먼저 주고 60자로 줄이지 않는다")
                .isEqualTo("그 마음이면 연습이 더 무겁겠어요. 오늘은 좋아하는 장면 대사 두 줄만 소리 내 읽어 봐도 좋아요. 연습하는 대본이 있어요?");
        assertThat(PurposeLoop.view(PurposeRouter.TALK_PREFIX + "concern", asked.session().coachingState()).step()).isEqualTo("need");

        org.mockito.Mockito.clearInvocations(model);
        var done = coach().turn(asked.session(), "아직 대본이 없어요", UUID.randomUUID(), null);
        verify(model, never()).classify(anyList(), anyString(), anyList());
        var prompts = ArgumentCaptor.forClass(String.class);
        verify(model).reply(isNull(), anyList(), prompts.capture());
        assertThat(prompts.getValue()).contains("연습용 대사를 코치가 직접 써서", "더 묻지 않는다");
        assertThat(done.reply().message()).as("연습용이라고 밝힌 코치 대사는 배우가 적지 않았어도 떼지 않는다")
                .contains("\"왜 이제 와?\"", "따지듯 말해 봐도 좋아요");
        assertThat(PurposeLoop.view(PurposeRouter.TALK_PREFIX + "concern", done.session().coachingState()).step()).isEqualTo("wrap");
    }

    @Test void aTextDontKnowInTalkIsDirectedAtOnce() {
        String stuckOpening = """
                <설계>
                입력: 영상 없음 (말로 하는 코칭)
                장면: 모름 | 모름 | 모름
                대사 시간: 없음
                </설계>
                <코치>
                어떤 게 막혔어요?
                </코치>""";
        when(model.reply(isNull(), anyList(), anyString())).thenReturn(stuckOpening,
                "상대 줄과 내 줄을 한 쌍씩 소리 내 읽어 봐도 좋아요. 특히 막히는 대사가 있으면 적어 줄래요?\n<보기>\n첫 대사부터요\n긴 대사요\n처음부터 끝까지요\n</보기>",
                "연습용으로 이 두 줄 써 봐요. \"잠깐만.\" \"할 말 있어.\"\n상대를 멈춰 세우듯 말해 봐도 좋아요.");
        when(model.classify(anyList(), anyString(), anyList())).thenReturn("{\"signals\":[\"answered\"]}", "{\"signals\":[\"not_yet\"]}");
        var opened = coach().turn(fresh("stuck"), null, UUID.randomUUID(), null);
        var line = coach().turn(opened.session(), "대사가 입에 안 붙어요", UUID.randomUUID(), null);
        assertThat(line.reply().message()).startsWith("상대 줄과 내 줄을 한 쌍씩");
        var done = coach().turn(line.session(), "모르겠어요", UUID.randomUUID(), null);
        assertThat(PurposeLoop.view(PurposeRouter.TALK_PREFIX + "stuck", done.session().coachingState()).step())
                .as("영상 없이 말로는 첫 「모르겠어요」부터 더 묻지 않는다").isEqualTo("wrap");
        assertThat(done.reply().message()).contains("\"잠깐만.\"");
    }

    /** SOMA-1291(#1766 리뷰): 정리 응답의 질문 떼기가 따옴표 안 「? 」에서 나눠 「연습용」과 대사 앞 반쪽을 지웠다. */
    @Test void wrapKeepsAPracticeLineWithAQuestionMarkInside() {
        String need = "그 마음이면 연습이 더 무겁겠어요. 오늘은 좋아하는 장면 대사 두 줄만 소리 내 읽어 봐도 좋아요. 연습하는 대본이 있어요?"
                + "\n<보기>\n아직 대본이 없어요\n대본은 있어요\n뭘 골라야 할지 몰라요\n</보기>";
        String wrap = "이런 인물로 해 봐요. 연습용으로 \"너 진짜 이럴 거야? 알았어.\" 이 두 줄을 상대를 포기하듯 내뱉어 봐도 좋아요.";
        when(model.reply(isNull(), anyList(), anyString())).thenReturn(CONCERN_OPENING, need, wrap);
        var opened = coach().turn(fresh("concern"), null, UUID.randomUUID(), null);
        var asked = coach().turn(opened.session(), "혼자 연습하는 게 막막해요", UUID.randomUUID(), null);
        var done = coach().turn(asked.session(), "아직 대본이 없어요", UUID.randomUUID(), null);
        assertThat(PurposeLoop.view(PurposeRouter.TALK_PREFIX + "concern", done.session().coachingState()).step()).isEqualTo("wrap");
        assertThat(done.reply().message())
                .isEqualTo("이런 인물로 해 봐요.\n연습용으로 \"너 진짜 이럴 거야? 알았어.\" 이 두 줄을 상대를 포기하듯 내뱉어 봐도 좋아요.");
    }
}
