package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;

import com.acttub.actingapi.integration.llm.StructuredJson;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.coaching.coach.domain.CoachReplyText;
import com.acttub.actingapi.coaching.coach.domain.ReplyBudget;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter;
import com.acttub.actingapi.coaching.coach.domain.PurposeHistory;
import com.acttub.actingapi.coaching.coach.domain.PurposeRouter;

/** 목적별 코칭(SOMA-719): 단계표, 버튼 판정, 숨은 칸 걷기, 화면 값. 모델을 부르지 않는다. */
class PurposeLoopTest {
    static final PracticeLoopRouter.Classified ANSWERED = new PracticeLoopRouter.Classified(PracticeLoopRouter.Kind.ANSWER, false, "model");

    static PracticeLoopRouter.Classified kind(PracticeLoopRouter.Kind kind) {
        return new PracticeLoopRouter.Classified(kind, false, "model");
    }

    static ObjectNode state(String json) {
        ObjectNode state = StructuredJson.MAPPER.createObjectNode();
        try {
            state.set(PurposeLoop.STATE_KEY, StructuredJson.MAPPER.readTree(json));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return state;
    }

    /** 리딩 녹음 코칭(SOMA-791): 들린 것 → 해 볼 것 → 정리. 정리 뒤 물음에는 정리를 다시 하지 않고 답한다. */
    @Test void readingStartsShortAndMovesToTryThenWrap() {
        assertThat(PurposeRouter.Purpose.READING.steps).containsExactly("hear", "try", "wrap");
        assertThat(PurposeRouter.Purpose.of("reading")).isEqualTo(PurposeRouter.Purpose.READING);
        assertThat(PurposeRouter.Purpose.of("talk:reading")).as("리딩 녹음은 말로 하는 갈래가 아니다").isNull();
        var heard = state("{\"step\":0,\"questions\":1,\"choices\":[{\"label\":\"남아 줄게\",\"at\":null}]}");
        var tried = PurposeRouter.decide(PurposeRouter.Purpose.READING, PurposeLoop.history(heard), "남아 줄게", PurposeLoop.pressed(heard, "남아 줄게"), null, 1);
        assertThat(tried.doing()).isEqualTo("try");
        assertThat(tried.answeredStep()).isEqualTo("hear");
        var trying = state("{\"step\":1,\"questions\":2}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.READING, PurposeLoop.history(trying), "달래면서요", null, ANSWERED, 2).wrap()).isTrue();
        var wrapped = state("{\"step\":2,\"questions\":2}");
        var asked = PurposeRouter.decide(PurposeRouter.Purpose.READING, PurposeLoop.history(wrapped), "예시로 읽어줄 수 있어요?", null,
                kind(PracticeLoopRouter.Kind.QUESTION), 3);
        assertThat(asked.doing()).isEqualTo("answer");
        assertThat(PurposeRouter.answersAfterWrap(asked)).isTrue();
        assertThat(PurposeLoop.firstPrompt(PurposeRouter.Purpose.READING, null)).contains("[리딩 녹음으로 하는 코칭]")
                .doesNotContain("[영상 없이 말로 하는 코칭]");
    }

    @Test void evaluateGoesFromTheCardToFixingTogether() {
        var card = state("{\"step\":0,\"choices\":[{\"label\":\"코치와 같이 고치기\",\"at\":null},{\"label\":\"다른 것도 봐 주세요\",\"at\":null}]}");
        String pressed = PurposeLoop.pressed(card, "코치와 같이 고치기");
        var turn = PurposeRouter.decide(PurposeRouter.Purpose.EVALUATE, PurposeLoop.history(card), "코치와 같이 고치기", pressed, null, 1);
        assertThat(turn.doing()).as("평가는 의도를 캐묻지 않고 바로 방법").isEqualTo("method");
        assertThat(turn.answeredStep()).as("고치기 버튼은 단계 답이 아니다").isNull();

        var another = PurposeRouter.decide(PurposeRouter.Purpose.EVALUATE, PurposeLoop.history(card), "다른 것도 봐 주세요",
                PurposeLoop.pressed(card, "다른 것도 봐 주세요"), null, 1);
        assertThat(another.doing()).isEqualTo("another");
        assertThat(another.step()).isEqualTo("card");
        var used = state("{\"step\":0,\"another\":1,\"choices\":[{\"label\":\"다른 것도 봐 주세요\",\"at\":null}]}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.EVALUATE, PurposeLoop.history(used), "다른 것도 봐 주세요", "다른 것도 봐 주세요", null, 2).doing())
                .as("다른 곳은 한 번만 더 보여 준다").isEqualTo("method");
    }

    @Test void aChipMovesOnWithoutTheClassifierAndIsRememberedAsTheStepAnswer() {
        var reason = state("{\"step\":0,\"choices\":[{\"label\":\"감정이 안 따라와요\",\"at\":null},{\"label\":\"잘 모르겠어요\",\"at\":null}]}");
        String pressed = PurposeLoop.pressed(reason, " 감정이 안 따라와요 ");
        assertThat(pressed).isEqualTo("감정이 안 따라와요");
        var turn = PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(reason), "감정이 안 따라와요", pressed, null, 1);
        assertThat(turn.doing()).isEqualTo("line");
        assertThat(turn.answeredStep()).isEqualTo("reason");
        assertThat(turn.kindLabel()).isEqualTo("버튼");
        assertThat(PurposeLoop.pressed(reason, "감정이 안 따라와서 답답해요")).as("직접 쓴 말은 버튼이 아니다").isNull();
    }

    @Test void aTimedChipMatchesWithOrWithoutItsTime() {
        var line = state("{\"step\":1,\"choices\":[{\"label\":\"0:12 \\\"취소해\\\"\",\"at\":12}]}");
        assertThat(PurposeLoop.pressed(line, "\"취소해\"")).isEqualTo("0:12 \"취소해\"");
        assertThat(PurposeLoop.pressed(line, "0:12 \"취소해\"")).isEqualTo("0:12 \"취소해\"");
    }

    @Test void namingALineWhileSayingHowItWasStuckSkipsTheLineQuestion() {
        var reason = state("{\"step\":0,\"lines\":[{\"at\":3,\"text\":\"가르쳐 줘\"},{\"at\":12,\"text\":\"취소해\"}]}");
        var turn = PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(reason), "취소해에서 감정이 안 올라와요", null, ANSWERED, 1);
        assertThat(turn.doing()).isEqualTo("seen");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(reason), "그냥 다 어색해요", null, ANSWERED, 1).doing()).isEqualTo("line");
        var near = state("{\"step\":0,\"lines\":[{\"at\":49,\"text\":\"좀 가르쳐 줘\"}]}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(near), "가르쳐 줘 비결이 뭐야 여기가 안돼요", null, ANSWERED, 1).doing())
                .as("받아 적은 대사와 조금 달라도 겹치면 짚은 것").isEqualTo("seen");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(reason), "그 '어여쁘다는 말은 취소해' 부분이요", null, ANSWERED, 1).doing())
                .as("받아 적지 못한 대사라도 배우가 따옴표로 따왔으면 짚은 것이다").isEqualTo("seen");
    }

    @Test void notKnowingIsAskedEasilyThenTheCoachProposesThenItMovesOn() {
        var first = state("{\"step\":2,\"stays\":0}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(first), "잘 모르겠어요", "잘 모르겠어요", null, 3).doing())
                .as("모르겠다 버튼은 바로 코치 생각을 내놓는다").isEqualTo("propose");
        var twice = PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(state("{\"step\":2,\"stays\":1,\"dont_knows\":1}")), "잘 모르겠어요", "잘 모르겠어요", null, 4);
        assertThat(twice.wrap()).as("대화에서 두 번째 모르겠다면 더 묻지 않고 코치가 정해 준다").isTrue();
        assertThat(twice.direct()).isTrue();
        assertThat(PurposeLoop.instruction(twice, state("{}"), "잘 모르겠어요", null)).contains("더 묻지 않는다");
        var again = state("{\"step\":2,\"stays\":1}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(again), "음", null, kind(PracticeLoopRouter.Kind.SHORT), 4).doing())
                .isEqualTo("propose");
        var stuck = state("{\"step\":2,\"stays\":2}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(stuck), "음", null, kind(PracticeLoopRouter.Kind.SHORT), 5).doing())
                .as("두 번 머물면 다음 단계").isEqualTo("method");
    }

    @Test void questionsAreAnsweredCorrectionsAcceptedMethodRequestsJumpAndStopEnds() {
        var intent = state("{\"step\":1,\"stays\":0}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.EVALUATE, PurposeLoop.history(intent), "왜요?", null, kind(PracticeLoopRouter.Kind.QUESTION), 2).doing())
                .isEqualTo("answer");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.EVALUATE, PurposeLoop.history(intent), "아닌데요", null, kind(PracticeLoopRouter.Kind.CORRECTION), 2).doing())
                .isEqualTo("accept");
        var method = PurposeRouter.decide(PurposeRouter.Purpose.EVALUATE, PurposeLoop.history(intent), "그래서 어떻게 해요?", null, kind(PracticeLoopRouter.Kind.METHOD), 2);
        assertThat(method.wrap() && method.direct()).as("방법을 달라면 바로 코치가 정해 준다").isTrue();
        var stop = PurposeRouter.decide(PurposeRouter.Purpose.EVALUATE, PurposeLoop.history(intent), "그만", null, kind(PracticeLoopRouter.Kind.STOP), 2);
        assertThat(stop.end()).isTrue();
        assertThat(PurposeLoop.status(stop, "")).contains("할 일: 끝");
    }

    @Test void aQuestionAskedAlongWithAnAnswerIsAnsweredFirst() {
        var asked = new PracticeLoopRouter.Classified(PracticeLoopRouter.Kind.ANSWER, false, "model", "question", true, false, false, false);
        var turn = PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(state("{\"step\":2}")), "알려 주려고요. 근데 왜요?", null, asked, 3);
        assertThat(turn.doing()).isEqualTo("method");
        assertThat(turn.asked()).isTrue();
        assertThat(PurposeLoop.instruction(turn, state("{\"step\":2}"), "알려 주려고요. 근데 왜요?", null)).contains("그 물음에 먼저");
    }

    @Test void stuckAndCharacterAskAtMostTwiceThenTheCoachDecides() {
        var asked2 = state("{\"step\":1,\"questions\":2}");
        var turn = PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(asked2), "0:12 \"취소해\"", null, ANSWERED, 2);
        assertThat(turn.wrap() && turn.direct()).isTrue();
        var why = PurposeRouter.decide(PurposeRouter.Purpose.CHARACTER, PurposeLoop.history(state("{\"step\":1,\"questions\":2}")), "왜요?", null, kind(PracticeLoopRouter.Kind.QUESTION), 2);
        assertThat(why.wrap() && why.asked()).as("물음엔 정리 첫 문장에서 답한다").isTrue();
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(state("{\"step\":0,\"questions\":1}")), "감정이 안 따라와요", null, ANSWERED, 1).doing())
                .isEqualTo("line");
        assertThat(PurposeLoop.asksNothing(PurposeRouter.Purpose.EVALUATE)).isTrue();
    }

    @Test void anActorQuestionTheClassifierMissedIsStillAnsweredFirst() {
        var turn = PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(state("{\"step\":1,\"questions\":1}")), "그게 무슨 뜻이에요", null, ANSWERED, 2);
        assertThat(turn.asked()).isTrue();
        assertThat(PurposeRouter.asksSomething("그냥 알려주려고요")).isFalse();
        for (String q : List.of("왜요", "그게 무슨 뜻이죠", "뭔 뜻인지", "그래서 어떻게 해요", "어떻게 하는 건데", "어케 하라는", "이거 맞아?", "왜 그래야 돼"))
            assertThat(PurposeRouter.asksSomething(q)).as(q).isTrue();
        assertThat(PurposeRouter.asksSomething(null)).isFalse();
        var stayedTwice = PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(state("{\"step\":1,\"stays\":2}")), "왜요", null,
                kind(PracticeLoopRouter.Kind.QUESTION), 2);
        assertThat(stayedTwice.advanced() && stayedTwice.asked()).as("두 번 머물러 넘어가도 물음엔 먼저 답한다").isTrue();
        var cell = PurposeRouter.Turn.moving(PurposeRouter.Purpose.CHARACTER, "cell", "답", false, "view");
        assertThat(PurposeLoop.instruction(cell, state("{}"), "엄마요", null)).doesNotContain("(영상)으로 채운다");
        var wrap = PurposeRouter.Turn.moving(PurposeRouter.Purpose.CHARACTER, "wrap", "답", false, "cell");
        assertThat(PurposeLoop.instruction(wrap, state("{}"), "엄마요", null)).contains("(영상)으로 채운다", "다른 가능성");
    }

    @Test void theReplyCapForcesTheWrap() {
        var intent = state("{\"step\":1}");
        var turn = PurposeRouter.decide(PurposeRouter.Purpose.EVALUATE, PurposeLoop.history(intent), "왜요?", null, kind(PracticeLoopRouter.Kind.QUESTION),
                ReplyBudget.PURPOSE - 1);
        assertThat(turn.wrap()).isTrue();
        assertThat(PurposeLoop.status(turn, "붙잡듯 말해 봐도 좋아요")).contains("할 일: " + PracticeLoopRouter.WRAP_UP, "다음 테이크: 붙잡듯 말해 봐도 좋아요");
    }

    @Test void characterAsksUpToThreeCellsThenWrapsEarlierWhenTheCardIsFull() {
        var view = state("{\"step\":0,\"cells\":0}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.CHARACTER, PurposeLoop.history(view), "망설이는 사람", null, ANSWERED, 1).doing()).isEqualTo("cell");
        var third = state("{\"step\":1,\"cells\":3}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.CHARACTER, PurposeLoop.history(third), "엄마", null, ANSWERED, 4).doing()).isEqualTo("wrap");
        var full = new StringBuilder("{\"step\":1,\"cells\":1,\"character_card\":{\"cells\":[");
        for (int i = 0; i < 6; i++) full.append(i == 0 ? "" : ",").append("{\"key\":\"k").append(i).append("\"}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.CHARACTER, PurposeLoop.history(state(full + "]}}")), "응", null, ANSWERED, 2).doing())
                .isEqualTo("wrap");
    }

    @Test void hiddenBlocksAreReadAndNeverShown() {
        String raw = """
                "취소해"에선 화내는 사람처럼 들려요. 그때 상대한테 뭘 하고 싶었어요?
                <보기>
                - 0:12 붙잡고 싶었어요
                - 따지고 싶었어요
                - 잘 모르겠어요
                - 직접 쓰기
                - 밀어내고 싶었어요
                - 하나 더
                </보기>
                <장면>헤어지자는 말을 들은 밤 | 헬레네 | 모름</장면>""";
        var out = PurposeLoop.extract(raw);
        assertThat(out.choices()).extracting(PurposeView.Choice::label).containsExactly("붙잡고 싶었어요", "따지고 싶었어요", "밀어내고 싶었어요");
        assertThat(out.choices().getFirst().at()).isEqualTo(12);
        assertThat(LenientJson.asText(out.scene().path("character"))).isEqualTo("헬레네");
        assertThat(LenientJson.asText(out.scene().path("partner"))).as("모르는 칸은 빈 문자열").isEmpty();
        assertThat(CoachReplyText.parse(raw).message()).isEqualTo("\"취소해\"에선 화내는 사람처럼 들려요. 그때 상대한테 뭘 하고 싶었어요?");
    }

    @Test void aStrayJamoStuckToTheEndOfAChoiceIsDropped() {
        var out = PurposeLoop.extract("""
                <보기>
                - 연습 방법을 바꾸고 싶어요
                - 객관적인 상태가 궁금해요ㄴ
                - 웃겨요 ㅋㅋ
                </보기>""");
        assertThat(out.choices()).extracting(PurposeView.Choice::label)
                .containsExactly("연습 방법을 바꾸고 싶어요", "객관적인 상태가 궁금해요", "웃겨요 ㅋㅋ");
    }

    @Test void anUnclosedChoiceBlockStopsAtTheNextTag() {
        var out = PurposeLoop.extract("""
                <보기>
                - 엄마를 붙잡고 싶어요
                - 상대가 의심이 많아요
                - 무슨 생각인지 알고 싶어요<인물 카드>
                누구: 상처 줄까 봐 망설이는 사람 (내 말)
                </인물 카드>""");
        assertThat(out.choices()).extracting(PurposeView.Choice::label)
                .containsExactly("엄마를 붙잡고 싶어요", "상대가 의심이 많아요", "무슨 생각인지 알고 싶어요");
        assertThat(LenientJson.asText(out.characterCard().path("cells").get(0).path("value"))).isEqualTo("상처 줄까 봐 망설이는 사람");

        assertThat(PurposeLoop.extract("<보기>\n- 하나요\n- 둘이요\n<인물 카드>\n누구: 망설이는 사람\n</인물 카드>").choices())
                .extracting(PurposeView.Choice::label).as("다음 줄 태그도 버튼이 되지 않는다").containsExactly("하나요", "둘이요");
    }

    @Test void emojiAndSymbolsAreDroppedFromChoices() {
        var out = PurposeLoop.extract("""
                <보기>
                - 상대가 의심이 많아요 📂
                - 👍
                - 좋아요~ ❤️
                - 정말요?!
                </보기>""");
        assertThat(out.choices()).extracting(PurposeView.Choice::label)
                .containsExactly("상대가 의심이 많아요", "좋아요~", "정말요?!");
    }

    @Test void theResultCardAndTheCharacterCardAreParsed() {
        var card = PurposeLoop.extract("""
                붙잡는 게 보였어요.
                <카드>
                잘 된 곳: 0:03 "가르쳐 줘"에서 붙잡는 마음이 보여요
                아쉬운 곳: [0:12] "취소해"에서 화내는 쪽으로 들려요
                다음 테이크: "취소해"에서 붙잡듯 말해 봐도 좋아요
                </카드>""").card();
        assertThat(LenientJson.asInt(card.path("good").path("at"))).isEqualTo(3);
        assertThat(LenientJson.asInt(card.path("issue").path("at"))).isEqualTo(12);
        assertThat(LenientJson.asText(card.path("issue").path("text"))).isEqualTo("\"취소해\"에서 화내는 쪽으로 들려요");
        assertThat(card.path("next").path("at").isNull()).isTrue();
        assertThat(LenientJson.asText(PurposeLoop.extract("<카드>\n아쉬운 곳: 0:11-0:35 손이 많아요\n</카드>").card().path("issue").path("text")))
                .as("구간이면 시작 시간만 쓰고 글에 남기지 않는다").isEqualTo("손이 많아요");

        var person = PurposeLoop.extract("""
                <인물 카드>
                누구: 상처 줄까 봐 망설이는 사람 (내 말)
                바라는 것: 엄마가 먼저 알아채 주기 (같이 찾음)
                막는 것: 없음
                하는 일: 말을 돌려 떠보기
                </인물 카드>""").characterCard();
        assertThat(person.path("cells")).extracting(cell -> LenientJson.asText(cell.path("key"))).containsExactly("who", "want", "action");
        assertThat(LenientJson.asText(person.path("cells").get(0).path("source"))).isEqualTo("내 말");
        assertThat(LenientJson.asText(person.path("cells").get(2).path("source"))).as("출처가 없으면 같이 찾음").isEqualTo("같이 찾음");
    }

    @Test void heardLinesComeFromTheDesignOnlyWhenSpeechWasConfirmed() {
        String design = "대사 확인: 확인됨\n대사 시간: 0:03 \"가르쳐 줘\" / 0:12 \"취소해\" / 1:05 「다신 안 와」";
        assertThat(PurposeLoop.lines(design)).extracting(line -> LenientJson.asInt(line.path("at"))).containsExactly(3, 12, 65);
        assertThat(PurposeLoop.lines("대사 확인: 확인 안 됨\n대사 시간: 0:03 \"가르쳐 줘\"")).isEmpty();
        assertThat(LenientJson.asText(PurposeLoop.scene("장면: 헤어지자는 말을 들은 밤 | 모름 | 연인").path("situation"))).isEqualTo("헤어지자는 말을 들은 밤");
    }

    @Test void rememberedStateBecomesWhatTheScreenDraws() {
        ObjectNode state = StructuredJson.MAPPER.createObjectNode();
        var opening = PurposeLoop.extract("<카드>\n잘 된 곳: 0:03 붙잡는 게 보여요\n아쉬운 곳: 0:12 화내는 쪽으로 들려요\n</카드>");
        PurposeLoop.rememberOpening(state, PurposeRouter.Purpose.EVALUATE, opening,
                "대사 확인: 확인됨\n대사 시간: 0:03 \"가르쳐 줘\"\n장면: 이별 직후 | 헬레네 | 연인", true);
        var view = PurposeLoop.view("evaluate", state);
        assertThat(view.step()).isEqualTo("card");
        assertThat(view.choices()).extracting(PurposeView.Choice::label).containsExactly("코치와 같이 고치기", "다른 것도 봐 주세요");
        assertThat(view.card().issue().at()).isEqualTo(12);
        assertThat(view.lines()).containsExactly(new PurposeView.Line(3, "가르쳐 줘"));
        assertThat(view.scene().partner()).isEqualTo("연인");

        var wrap = PurposeRouter.Turn.moving(PurposeRouter.Purpose.EVALUATE, "wrap", "버튼", true, "method");
        PurposeLoop.remember(state, wrap, PurposeLoop.extract("정리\n<보기>\n남은 버튼\n</보기>"), true);
        assertThat(PurposeLoop.view("evaluate", state).choices()).as("정리 뒤에는 버튼이 없다").isEmpty();
        var wrapped = StructuredJson.MAPPER.createObjectNode();
        PurposeLoop.remember(wrapped, wrap, PurposeLoop.extract("정리"), "\"취소해\"에서 붙잡듯 말해 봐도 좋아요", true);
        assertThat(PurposeLoop.view("evaluate", wrapped).card().next().text()).as("정리의 행동이 카드의 다음 테이크").isEqualTo("\"취소해\"에서 붙잡듯 말해 봐도 좋아요");
        assertThat(PurposeLoop.view(null, state)).isNull();
    }

    @Test void aRewrittenCardKeepsEarlierTimesAndTheWrapKeepsTheSpotItFixed() {
        var first = PurposeLoop.cardOf("잘 된 곳: 0:10 웃는 게 보여요\n아쉬운 곳: 0:22 한숨이 준비된 것 같아요\n다음 테이크: 떠올려 봐도 좋아요");
        var another = PurposeLoop.mergeCard(first, PurposeLoop.cardOf("잘 된 곳: 웃는 게 보여요\n아쉬운 곳: 눈을 돌리면 상대가 없어져요"), false);
        assertThat(LenientJson.asInt(another.path("good").path("at"))).as("같은 줄은 앞 시간을 살린다").isEqualTo(10);
        assertThat(LenientJson.asText(another.path("issue").path("text"))).isEqualTo("눈을 돌리면 상대가 없어져요");
        assertThat(another.path("issue").path("at").isNull()).isTrue();
        var wrapped = PurposeLoop.mergeCard(first, PurposeLoop.cardOf("잘 된 곳: 다르게 쓴 줄\n아쉬운 곳: 배우 말대로 고친 줄\n다음 테이크: 매달려 봐도 좋아요"), true);
        assertThat(LenientJson.asInt(wrapped.path("issue").path("at"))).as("정리가 고쳐 쓴 줄도 같은 곳의 시간을 살린다").isEqualTo(22);
        assertThat(LenientJson.asText(wrapped.path("issue").path("text"))).isEqualTo("배우 말대로 고친 줄");
        assertThat(LenientJson.asText(wrapped.path("next").path("text"))).isEqualTo("매달려 봐도 좋아요");
    }

    @Test void leadingTimesAreReadWithoutARegex() {
        assertThat(PurposeLoop.leadTime("0:12 \"취소해\"")).isEqualTo(new PurposeLoop.Lead(12, 5));
        assertThat(PurposeLoop.leadTime(" [1:05] 돌아서는 곳").seconds()).isEqualTo(65);
        assertThat(PurposeLoop.leadTime("0:11-0:35 손이 많아요").end()).isEqualTo("0:11-0:35 ".length());
        assertThat(PurposeLoop.leadTime("12:345 아님")).isNull();
        assertThat(PurposeLoop.leadTime("붙잡고 싶었어요")).isNull();
        assertThat(PurposeLoop.leadTime("3:4")).isNull();
        assertThat(PurposeLoop.splitSource("엄마가 먼저 알아채 주기 （같이 찾음）")).containsExactly("엄마가 먼저 알아채 주기", "같이 찾음");
        assertThat(PurposeLoop.splitSource("말을 돌려 떠보기 (내 말)")).containsExactly("말을 돌려 떠보기", "내 말");
        assertThat(PurposeLoop.splitSource("망설이는 사람 (아마도)")).containsExactly("망설이는 사람 (아마도)", "같이 찾음");
    }

    @Test void stepAnswersAreKeptForTheNextReply() {
        ObjectNode state = StructuredJson.MAPPER.createObjectNode();
        PurposeLoop.rememberAnswer(state, "reason", "  감정이  안 따라와요 ");
        var turn = PurposeRouter.Turn.moving(PurposeRouter.Purpose.STUCK, "line", "버튼", true, "reason");
        String instruction = PurposeLoop.instruction(turn, state, "감정이 안 따라와요", null);
        assertThat(instruction).contains("목적: 막힌 곳 풀기", "이번 응답이 하는 단계: 어느 대사인지",
                "배우가 「어떻게 막혔는지」 질문에 한 답: 감정이 안 따라와요", "(버튼을 눌렀다)", "[막힌 곳 풀기의 길]");
    }

    @Test void everyPurposeHasAFirstPrompt() {
        for (var purpose : PurposeRouter.Purpose.values()) {
            assertThat(PurposeLoop.firstPrompt(purpose, null)).startsWith("역할:").contains("<설계>", "</코치>");
        }
    }

    @Test void streamingHidesTheButtonsAndCards() {
        assertThat(VisibleCoachText.visible("어느 대사에서 그랬어요?\n<보기>\n0:12 \"취소해\"", false)).isEqualTo("어느 대사에서 그랬어요?\n");
        assertThat(VisibleCoachText.visible("정리예요.\n<인물 카드>\n누구: 망설이는 사람\n</인물 카드>", false)).isEqualTo("정리예요.\n");
        JsonNode none = null;
        assertThat(PurposeLoop.view("stuck", none).step()).isEqualTo("reason");
    }

    // ---- 한국어가 아닌 대화 ----

    @Test void anActorWhoDoesNotUseKoreanGetsTheLanguageDirectiveAtTheEndOfBothPrompts() {
        var turn = PurposeRouter.Turn.moving(PurposeRouter.Purpose.TALK_STUCK, "line", "답", false, "reason");
        for (String prompt : List.of(PurposeLoop.firstPrompt(PurposeRouter.Purpose.TALK_STUCK, Locale.ENGLISH),
                PurposeLoop.instruction(turn, state("{}"), "I freeze at the end", Locale.ENGLISH))) {
            assertThat(prompt).contains("[Output language]", "in English", "Keep every tag, field name and fixed value in Korean")
                    .endsWith("at most 30 characters.");
        }
        assertThat(PurposeLoop.firstPrompt(PurposeRouter.Purpose.TALK_STUCK, Locale.KOREAN))
                .isEqualTo(PurposeLoop.firstPrompt(PurposeRouter.Purpose.TALK_STUCK, null)).doesNotContain("[Output language]");
    }

    @Test void fixedButtonsAreShownInEnglishAndStillReadAsTheSameButton() {
        ObjectNode state = StructuredJson.MAPPER.createObjectNode();
        PurposeLoop.rememberOpening(state, PurposeRouter.Purpose.TALK_STUCK,
                PurposeLoop.extract("<보기>\nI can't feel it\nNot sure\n</보기>"), "", false);
        assertThat(PurposeLoop.view("talk:stuck", state).choices()).extracting(PurposeView.Choice::label)
                .containsExactly("I can't feel it", "Not sure");
        assertThat(PurposeLoop.pressed(state, "Not sure")).isEqualTo(PurposeRouter.DONT_KNOW);
        assertThat(PurposeLoop.pressed(state, "I can't feel it")).isEqualTo("I can't feel it");

        ObjectNode card = StructuredJson.MAPPER.createObjectNode();
        PurposeLoop.rememberOpening(card, PurposeRouter.Purpose.EVALUATE, PurposeLoop.extract(""), "", false);
        var labels = PurposeLoop.view("evaluate", card).choices().stream().map(PurposeView.Choice::label).toList();
        assertThat(labels).containsExactly("Fix it with the coach", "Show me something else");
        assertThat(labels).extracting(label -> PurposeLoop.pressed(card, label))
                .containsExactly(PurposeRouter.FIX_TOGETHER, PurposeRouter.ANOTHER);
    }

    @Test void theCharacterCardNamesItsCellsInTheActorsLanguage() {
        ObjectNode state = StructuredJson.MAPPER.createObjectNode();
        PurposeLoop.rememberOpening(state, PurposeRouter.Purpose.TALK_CHARACTER,
                PurposeLoop.extract("<인물 카드>\n누구: someone holding back (내 말)\n바라는 것: to be asked to stay (같이 찾음)\n</인물 카드>"), "", false);
        assertThat(PurposeLoop.view("talk:character", state).characterCard().cells()).extracting(PurposeView.Cell::label, PurposeView.Cell::value)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Who", "someone holding back"),
                        org.assertj.core.groups.Tuple.tuple("Wants", "to be asked to stay"));
    }

    // ---- 영상 없이 말로 (SOMA-745) ----

    @Test void theTalkMarkPicksTheTalkPurposesAndConcernNeedsIt() {
        assertThat(PurposeRouter.Purpose.of("talk:stuck")).isEqualTo(PurposeRouter.Purpose.TALK_STUCK);
        assertThat(PurposeRouter.Purpose.of("talk:character")).isEqualTo(PurposeRouter.Purpose.TALK_CHARACTER);
        assertThat(PurposeRouter.Purpose.of(" talk:concern ")).isEqualTo(PurposeRouter.Purpose.CONCERN);
        assertThat(PurposeRouter.Purpose.of("stuck")).isEqualTo(PurposeRouter.Purpose.STUCK);
        assertThat(PurposeRouter.Purpose.of("concern")).as("영상과 함께 온 고민 상담은 목적 없는 회차").isNull();
        assertThat(PurposeRouter.Purpose.of("talk:evaluate")).as("평가 받기는 영상 없이 할 수 없다").isNull();
        assertThat(PurposeRouter.Purpose.TALK_STUCK.id).as("화면에는 저장된 목적 그대로").isEqualTo("stuck");
        assertThat(PurposeRouter.Purpose.TALK_STUCK.steps).doesNotContain("seen");
        assertThat(PurposeRouter.Purpose.TALK_CHARACTER.character()).isTrue();
        assertThat(PurposeRouter.Purpose.CONCERN.talk()).isTrue();
        assertThat(PurposeRouter.Purpose.CHARACTER.talk()).isFalse();
        assertThat(PurposeLoop.view("talk:concern", null).step()).isEqualTo("concern");
    }

    @Test void theTalkModeIsAddedOnlyToTalkPromptsAndVideoPromptsStayTheSame() {
        assertThat(PurposeLoop.turnPrompt(PurposeRouter.Purpose.STUCK)).isEqualTo(PurposeLoop.turnPrompt());
        assertThat(PurposeLoop.turnPrompt(PurposeRouter.Purpose.TALK_STUCK)).startsWith(PurposeLoop.turnPrompt())
                .contains("[영상 없이 말로 하는 코칭]");
        assertThat(PurposeLoop.firstPrompt(PurposeRouter.Purpose.CHARACTER, null)).doesNotContain("[영상 없이 말로 하는 코칭]");
        for (PurposeRouter.Purpose purpose : List.of(PurposeRouter.Purpose.TALK_STUCK, PurposeRouter.Purpose.TALK_CHARACTER,
                PurposeRouter.Purpose.CONCERN)) {
            assertThat(PurposeLoop.firstPrompt(purpose, null)).contains("[영상 없이 말로 하는 코칭]", "영상 없이]");
            assertThat(PurposeLoop.talkOpening(purpose)).contains("영상 없이", PurposeLoop.label(purpose));
        }
    }

    @Test void everyTalkStepHasItsPromptFile() {
        for (PurposeRouter.Purpose purpose : List.of(PurposeRouter.Purpose.TALK_STUCK, PurposeRouter.Purpose.TALK_CHARACTER,
                PurposeRouter.Purpose.CONCERN)) {
            for (String step : purpose.steps.subList(1, purpose.steps.size())) {
                var turn = PurposeRouter.Turn.moving(purpose, step, "답", false, null);
                assertThat(PurposeLoop.instruction(turn, null, "말", null)).as(purpose + " " + step).contains("[이번 응답]", "영상 없이");
            }
        }
    }

    @Test void aTalkStuckAnswerThatQuotesTheLineSkipsWhichLine() {
        ObjectNode state = StructuredJson.MAPPER.createObjectNode();
        PurposeLoop.rememberOpening(state, PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.extract(""), "", true);
        var quoted = PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(state), "\"취소해\"에서 울먹거려요", null,
                new PracticeLoopRouter.Classified(PracticeLoopRouter.Kind.ANSWER, true, "model"), 1);
        assertThat(quoted.step()).isEqualTo("method");
        var plain = PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(state), "감정이 안 따라와요", null,
                new PracticeLoopRouter.Classified(PracticeLoopRouter.Kind.ANSWER, true, "model"), 1);
        assertThat(plain.step()).isEqualTo("line");
        var concern = StructuredJson.MAPPER.createObjectNode();
        PurposeLoop.rememberOpening(concern, PurposeRouter.Purpose.CONCERN, PurposeLoop.extract(""), "", true);
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.CONCERN, PurposeLoop.history(concern), "오디션이 무서워요", null,
                new PracticeLoopRouter.Classified(PracticeLoopRouter.Kind.ANSWER, true, "model"), 1).step()).isEqualTo("need");
    }

    @Test void theTalkCharacterWrapAndDirectionNeverAskForVideoCells() {
        var wrap = PurposeRouter.Turn.directing(PurposeRouter.Purpose.TALK_CHARACTER, "답", false, null, false);
        String instruction = PurposeLoop.instruction(wrap, null, "모르겠어요", null);
        assertThat(instruction).contains("배우가 한 말과 배우가 적은 대사로 직접 정한다", "(영상) 칸은 쓰지 않는다")
                .doesNotContain("코치가 영상에서 본 것으로 직접 정한다");
        var take = StructuredJson.MAPPER.createObjectNode();
        PurposeLoop.remember(take, wrap, PurposeLoop.extract(""), "지안 앞에서 기다려 봐도 좋아요", true);
        assertThat(take.path(PurposeLoop.STATE_KEY).has("card")).as("인물 정리는 결과 카드를 만들지 않는다").isFalse();
    }

    @Test void talkAnswersQuestionsAfterTheWrapInsteadOfWrappingAgain() {
        // 10/25 운영 afedbad8: 정리 뒤 "예시로 읽어줄 수 있어?"(방법 요청)에 정리를 한 번 더 하고 닫았다.
        var wrapped = state("{\"step\":3,\"questions\":2}");
        var method = PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(wrapped), "예시로 읽어줄 수 있어?", null,
                kind(PracticeLoopRouter.Kind.METHOD), 3);
        assertThat(method.doing()).isEqualTo("answer");
        assertThat(method.wrap()).isFalse();
        assertThat(method.end()).isFalse();
        assertThat(PurposeLoop.instruction(method, wrapped, "예시로 읽어줄 수 있어?", null)).contains("정리는 이미 했다");
        // 분류가 답이어도 물음표가 있으면 답한다(10/26 운영 2ccd52cd).
        var drama = PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(wrapped), "드라마에 나온 연기를 따라 하고싶으면 어떻게 하나요?", null, ANSWERED, 5);
        assertThat(drama.doing()).isEqualTo("answer");
        // 물음이 아니면 예전처럼 정리로 받는다.
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(wrapped), "해 볼게요", null, ANSWERED, 3).wrap()).isTrue();
        // 응답 상한은 그대로 정리한다.
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(wrapped), "왜요?", null,
                kind(PracticeLoopRouter.Kind.QUESTION), ReplyBudget.PURPOSE - 1).wrap()).isTrue();
        // 영상 코칭은 바꾸지 않는다.
        var videoWrapped = state("{\"step\":4,\"questions\":2}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(videoWrapped), "예시로 보여줄 수 있어?", null,
                kind(PracticeLoopRouter.Kind.METHOD), 3).wrap()).isTrue();
    }

    @Test void talkAnswersAQuestionEvenAtTheQuestionCap() {
        var asked2 = state("{\"step\":1,\"questions\":2}");
        var talk = PurposeRouter.decide(PurposeRouter.Purpose.TALK_CHARACTER, PurposeLoop.history(asked2), "왜요?", null, kind(PracticeLoopRouter.Kind.QUESTION), 2);
        assertThat(talk.doing()).isEqualTo("answer");
        assertThat(talk.wrap()).isFalse();
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.CHARACTER, PurposeLoop.history(asked2), "왜요?", null, kind(PracticeLoopRouter.Kind.QUESTION), 2).wrap())
                .as("영상 코칭은 예전처럼 상한에서 정리").isTrue();
    }

    @Test void talkAnswersAfterTheWrapCarryNoButtons() {
        ObjectNode wrapped = state("{\"step\":3,\"questions\":2,\"choices\":[]}");
        var turn = PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(wrapped), "예시로 읽어줄 수 있어?", null,
                kind(PracticeLoopRouter.Kind.METHOD), 3);
        PurposeLoop.remember(wrapped, turn, PurposeLoop.extract("<코치>팁</코치>\n<보기>\n하나\n</보기>"), true);
        assertThat(PurposeLoop.loop(wrapped).path("choices").size()).as("잘 모르겠어요도 붙이지 않는다").isZero();
        // 정리 전 답은 예전처럼 버튼과 잘 모르겠어요를 둔다.
        ObjectNode early = state("{\"step\":0,\"questions\":1}");
        var line = PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(early), "감정이 안 따라와요", null, ANSWERED, 1);
        PurposeLoop.remember(early, line, PurposeLoop.extract("<코치>어느 대사요?</코치>\n<보기>\n첫 대사\n</보기>"), true);
        assertThat(PurposeLoop.loop(early).path("choices").size()).isEqualTo(2);
    }

    @Test void talkAnswerAfterTheWrapLosesItsTrailingQuestion() {
        // 10/27 폰 재생 원문: 정리 뒤 답이 새 질문으로 끝났다.
        String reply = "긴 대사는 이유를 쪼개서 상대에게 하나씩 던지듯 해 보세요.\n지금 설득해야 하는 가장 큰 이유가 무엇인지부터 골라 볼까요?";
        assertThat(CoachReplyText.withoutQuestions(reply)).isEqualTo("긴 대사는 이유를 쪼개서 상대에게 하나씩 던지듯 해 보세요.");
        var turn = PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(state("{\"step\":3,\"questions\":2}")), "긴 대사는 어떻게 해요", null, ANSWERED, 4);
        assertThat(PurposeRouter.answersAfterWrap(turn)).isTrue();
    }

    /** SOMA-1291: 영상 없이 말로는 첫 「모르겠어요」부터 더 묻지 않고 코치가 정해 준다. 영상 있는 목적·리딩은 예전 그대로다. */
    @Test void talkDirectsOnTheFirstDontKnow() {
        var line = state("{\"step\":1,\"questions\":2,\"choices\":[{\"label\":\"첫 대사부터요\",\"at\":null},{\"label\":\"잘 모르겠어요\",\"at\":null}]}");
        var chip = PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(line), "잘 모르겠어요",
                PurposeLoop.pressed(line, "잘 모르겠어요"), null, 2);
        assertThat(chip.wrap()).isTrue();
        assertThat(chip.direct()).isTrue();
        assertThat(chip.dontKnow()).isTrue();
        assertThat(PurposeLoop.instruction(chip, line, "잘 모르겠어요", null)).contains("연습용 대사");
        var early = state("{\"step\":0,\"questions\":1}");
        for (PurposeRouter.Purpose talk : List.of(PurposeRouter.Purpose.TALK_STUCK, PurposeRouter.Purpose.TALK_CHARACTER, PurposeRouter.Purpose.CONCERN)) {
            var written = PurposeRouter.decide(talk, PurposeLoop.history(early), "잘 모르겠어요", null, kind(PracticeLoopRouter.Kind.MISSED), 1);
            assertThat(written.direct()).as(talk + " 글로 쓴 모르겠어요").isTrue();
            assertThat(written.wrap()).isTrue();
        }
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.TALK_CHARACTER, PurposeLoop.history(early), "모르겠어요", null, ANSWERED, 1).direct())
                .as("분류가 답으로 봐도 「모르겠어요」만 쓴 말이면 모르겠다").isTrue();
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(early), "뭘 원하는지 모르겠어요", null, ANSWERED, 1).doing())
                .as("무엇을 모르는지 말한 답은 단계를 밟는다").isEqualTo("line");
        // 영상 있는 목적은 예전처럼 처음엔 코치 생각을 내놓는다.
        var video = state("{\"step\":1,\"questions\":1}");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, PurposeLoop.history(video), "잘 모르겠어요", "잘 모르겠어요", null, 2).doing())
                .isEqualTo("propose");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.CHARACTER, PurposeLoop.history(video), "잘 모르겠어요", null, kind(PracticeLoopRouter.Kind.MISSED), 2).doing())
                .isEqualTo("easy");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.READING, PurposeLoop.history(state("{\"step\":0,\"questions\":1}")), "잘 모르겠어요", "잘 모르겠어요", null, 1).doing())
                .as("리딩 녹음은 바꾸지 않는다").isEqualTo("propose");
    }

    /** SOMA-1291: 대본·대사가 없다는 말(버튼 포함)은 영상 없이 말로에서 더 묻지 않고 코치가 정해 준다. */
    @Test void talkDirectsWhenTheActorHasNoScript() {
        var view = state("{\"step\":0,\"questions\":1,\"choices\":[{\"label\":\"속마음을 숨기는 사람\",\"at\":null},{\"label\":\"아직 대본이 없어요\",\"at\":null},{\"label\":\"잘 모르겠어요\",\"at\":null}]}");
        var chip = PurposeRouter.decide(PurposeRouter.Purpose.TALK_CHARACTER, PurposeLoop.history(view), "아직 대본이 없어요",
                PurposeLoop.pressed(view, "아직 대본이 없어요"), null, 1);
        assertThat(chip.wrap()).isTrue();
        assertThat(chip.direct()).isTrue();
        assertThat(chip.dontKnow()).isFalse();
        assertThat(chip.kindLabel()).isEqualTo("버튼");
        var need = state("{\"step\":1,\"questions\":2}");
        var asked = PurposeRouter.decide(PurposeRouter.Purpose.CONCERN, PurposeLoop.history(need), "대본을 어디서 골라?", null, ANSWERED, 2);
        assertThat(asked.direct()).isTrue();
        assertThat(asked.asked()).as("함께 물은 것에는 정리 첫 문장에서 답한다").isTrue();
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(state("{\"step\":0,\"questions\":1}")), "대사가 없어요", null, ANSWERED, 1).direct())
                .isTrue();
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.TALK_STUCK, PurposeLoop.history(state("{\"step\":0,\"questions\":1}")), "상대 대사가 없어서 혼자 해요", null, ANSWERED, 1).doing())
                .as("상대 대사가 없다는 말은 대본이 없다는 뜻이 아니다").isEqualTo("line");
        // 영상 있는 목적은 바꾸지 않는다.
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.CHARACTER, PurposeLoop.history(view), "아직 대본이 없어요", null, ANSWERED, 1).doing())
                .isEqualTo("cell");
    }

    @Test void evaluationNeverReceivesATaskThatAsksAQuestion() {
        for (String doing : List.of("answer", "accept", "easy", "propose", "method")) {
            var turn = new PurposeRouter.Turn(PurposeRouter.Purpose.EVALUATE, "method", doing, false, false, "답", false, null, false, false, false);
            assertThat(PurposeLoop.instruction(turn, null, "말", null)).as(doing).contains("물음표를 쓰지 않는다")
                    .doesNotContain("질문 한 문장", "둘 중 고르는 질문");
        }
    }

    @Test void buttonsWalkEveryStepWhileTypedAnswersStopAfterTwoQuestions() {
        var afterTwoQuestions = PurposeLoop.history(state("{\"step\":1,\"questions\":2}"));
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, afterTwoQuestions, "0:12 \"취소해\"", "0:12 \"취소해\"", null, 2).doing())
                .isEqualTo("seen");
        assertThat(PurposeRouter.decide(PurposeRouter.Purpose.STUCK, afterTwoQuestions, "취소해 할 때요", null, ANSWERED, 2).doing())
                .isEqualTo("wrap");
    }

    @Test void talkSecondRepliesGiveSomethingToTryAndMayRunLonger() {
        for (String step : List.of("line", "need", "cell")) {
            var purpose = switch (step) {
                case "line" -> PurposeRouter.Purpose.TALK_STUCK;
                case "need" -> PurposeRouter.Purpose.CONCERN;
                default -> PurposeRouter.Purpose.TALK_CHARACTER;
            };
            var turn = PurposeRouter.Turn.moving(purpose, step, "답", false, null);
            assertThat(PurposeLoop.replyLength(purpose, turn).target()).as(step).isEqualTo(90);
            assertThat(PurposeLoop.instruction(turn, null, "말", null)).as(step).contains("해 봐도 좋아요", "90자 안쪽");
        }
        assertThat(PurposeLoop.replyLength(PurposeRouter.Purpose.STUCK, PurposeRouter.Turn.moving(PurposeRouter.Purpose.STUCK, "line", "답", false, null)))
                .as("영상 있는 막힌 곳은 그대로").isEqualTo(ReplyLength.SHORT);
        assertThat(PurposeLoop.firstPrompt(PurposeRouter.Purpose.TALK_CHARACTER, null)).contains("어떤 작품의 누구예요?", "아직 대본이 없어요")
                .doesNotContain("어떤 사람이라고 봤어요?\" 또는");
        var answered = state("{\"step\":1,\"answers\":{\"view\":\"햄릿의 오필리아\"}}");
        assertThat(PurposeLoop.instruction(PurposeRouter.Turn.moving(PurposeRouter.Purpose.TALK_CHARACTER, "cell", "답", false, "view"), answered, "말", null))
                .contains("배우가 「어떤 작품의 누구인지」 질문에 한 답: 햄릿의 오필리아");
    }

    @Test void thePurposeHistoryIsReadOnceWithZeroForMissingCountsAndBlankForNonTextLines() {
        var empty = PurposeLoop.history(null);
        assertThat(empty).isEqualTo(new PurposeHistory(0, 0, 0, 0, 0, 0, 0, List.of(), -1));
        assertThat(PurposeLoop.history(state("{\"step\":\"x\",\"lines\":{\"text\":\"대사\"}}")))
                .as("숫자가 아니면 0, 배열이 아닌 대사 칸은 없는 것").isEqualTo(empty);
        var history = PurposeLoop.history(state("""
                {"step":2,"stays":1,"dont_knows":1,"another":1,"questions":2,"cells":3,"resumed_at":"4",
                 "character_card":{"cells":{"누구":{},"직전 상황":{}}},
                 "lines":[{"text":"가르쳐 줘"},{"at":3},"그냥 글",{"text":7}]}
                """));
        assertThat(history).isEqualTo(new PurposeHistory(2, 1, 1, 1, 2, 3, 2, List.of("가르쳐 줘", "", "", "7"), 4));
    }
}
