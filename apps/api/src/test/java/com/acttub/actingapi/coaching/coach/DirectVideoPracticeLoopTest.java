package com.acttub.actingapi.coaching.coach;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.acttub.actingapi.integration.llm.StructuredJson;
import com.acttub.actingapi.integration.observation.DirectVideoModel;
import com.acttub.actingapi.platform.web.OutputLanguage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import com.acttub.actingapi.platform.json.LenientJson;

/** 연습 루프의 글 다듬기·언어 판단·숨은 상태 칸·노트 재료. */
class DirectVideoPracticeLoopTest {
    static CoachSessionSnapshot session(JsonNode state, String situation, String kind, String subBranch, String detail, String... turns) {
        var list = new ArrayList<CoachTurnSnapshot>();
        for (int i = 0; i < turns.length; i++) list.add(new CoachTurnSnapshot(i % 2 == 0 ? "ai" : "actor", turns[i]));
        return new CoachSessionSnapshot(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, situation, "", "", 8000,
                kind, subBranch, detail, "open", "", list, PriorContext.EMPTY, "three_layers_v1", 0, state, null);
    }

    static ObjectNode state(String design, String... statuses) {
        ObjectNode state = StructuredJson.MAPPER.createObjectNode();
        ObjectNode loop = state.putObject(DirectVideoPracticeLoop.STATE_KEY).put("design", design);
        ArrayNode array = loop.putArray("statuses");
        for (String status : statuses) array.add(status);
        return state;
    }

    @Test void fixedMessagesFollowTheReplyLanguage() {
        assertThat(DirectVideoPracticeLoop.brokenRetryNote(Locale.ENGLISH)).startsWith("[Rewrite]\nYour last answer was unrelated text.");
        assertThat(DirectVideoPracticeLoop.emptyRetryNote(Locale.ENGLISH)).startsWith("[Rewrite]\nYour last answer had no words");
        assertThat(DirectVideoPracticeLoop.timestampRetryNote(Locale.ENGLISH)).startsWith("[Rewrite]\nYour last answer pointed to a passage");
        assertThat(DirectVideoPracticeLoop.notActingMessage(Locale.ENGLISH)).isEqualTo("I couldn't find an acting scene in this video.\n"
                + "Record a scene where you say your lines with your face and voice in the shot. You can also get coaching by talking, without a video.");
        assertThat(DirectVideoPracticeLoop.tooShortMessage(Locale.ENGLISH)).isEqualTo("The video was too short to see your acting.\n"
                + "Record a scene of you saying your lines out loud for more than 3 seconds. You can also get coaching by talking, without a video.");
        assertThat(DirectVideoPracticeLoop.notActingMessage(Locale.KOREAN)).startsWith("이 영상에서는 연기 장면을 찾지 못했어요.\n")
                .contains("영상 없이 말로 코칭 받기");
        assertThat(DirectVideoPracticeLoop.tooShortMessage(Locale.KOREAN)).startsWith("영상이 너무 짧아서 연기를 볼 수 없었어요.\n")
                .contains("3초 넘게", "영상 없이 말로 코칭 받기");
        assertThat(DirectVideoPracticeLoop.audioUnavailableMessage(Locale.ENGLISH))
                .isEqualTo("We can't hear the video's audio.\nPlease upload a video with audible sound.");
        assertThat(DirectVideoPracticeLoop.brokenRetryNote(Locale.KOREAN)).startsWith("[다시 쓰기]");
    }

    @Test void theActorsLanguageComesFromTheirWordsOrExplicitRequests() {
        assertThat(DirectVideoPracticeLoop.actorLanguage(null, "Please answer in English")).isEqualTo(Locale.ENGLISH);
        assertThat(DirectVideoPracticeLoop.actorLanguage(null, "please answer in korean")).isNull();
        assertThat(DirectVideoPracticeLoop.actorLanguage(null, "これはテストです")).isEqualTo(Locale.JAPANESE);
        assertThat(DirectVideoPracticeLoop.actorLanguage(null, "ok")).isNull();
        CoachSessionSnapshot english = session(null, "A woman stops her partner at the door", "그 외", "그 외", "", "질문", "그만");
        assertThat(DirectVideoPracticeLoop.actorLanguage(english, "")).isEqualTo(Locale.ENGLISH);
        CoachSessionSnapshot dotted = session(null, ".", "그 외", "그 외", "", "질문", "ok");
        assertThat(DirectVideoPracticeLoop.actorLanguage(dotted, null)).isNull();
        assertThat(CoachReplyText.languageOf("ok fine")).isEqualTo(Locale.ROOT);
    }

    @Test void markersAreStoredOnceUnderTheLoopKey() {
        ObjectNode state = StructuredJson.MAPPER.createObjectNode();
        DirectVideoPracticeLoop.rememberPersona(state, "advisor-1");
        DirectVideoPracticeLoop.rememberFlow(state, "b");
        DirectVideoPracticeLoop.rememberFlow(state, "a");
        DirectVideoPracticeLoop.rememberCoachModel(state, "b");
        DirectVideoPracticeLoop.rememberCoachModel(state, "a");
        DirectVideoPracticeLoop.markInputIssue(state, "silent");
        DirectVideoPracticeLoop.markNotActing(state, "뉴스");
        assertThat(DirectVideoPracticeLoop.storedPersona(state)).isEqualTo("advisor-1");
        assertThat(LenientJson.asText(state.path(DirectVideoPracticeLoop.STATE_KEY).path("flow"))).isEqualTo("b");
        assertThat(DirectVideoPracticeLoop.storedCoachModel(state)).isEqualTo("b");
        assertThat(DirectVideoPracticeLoop.wasCut(state)).isTrue();
        assertThat(LenientJson.asText(state.path(DirectVideoPracticeLoop.STATE_KEY).path("input_issue"))).isEqualTo("silent");
        assertThat(DirectVideoPracticeLoop.storedPersona(null)).isEmpty();
        assertThat(DirectVideoPracticeLoop.storedCoachModel(null)).isEmpty();
        ObjectNode issueOnly = StructuredJson.MAPPER.createObjectNode();
        DirectVideoPracticeLoop.markInputIssue(issueOnly, "silent");
        ObjectNode notActingOnly = StructuredJson.MAPPER.createObjectNode();
        DirectVideoPracticeLoop.markNotActing(notActingOnly, "뉴스");
        assertThat(DirectVideoPracticeLoop.wasCut(issueOnly)).isTrue();
        assertThat(DirectVideoPracticeLoop.wasCut(notActingOnly)).isTrue();
        ObjectNode modelOnly = StructuredJson.MAPPER.createObjectNode();
        DirectVideoPracticeLoop.rememberCoachModel(modelOnly, "a");
        ObjectNode flowOnly = StructuredJson.MAPPER.createObjectNode();
        DirectVideoPracticeLoop.rememberFlow(flowOnly, "a");
        assertThat(DirectVideoPracticeLoop.storedCoachModel(modelOnly)).isEqualTo("a");
        assertThat(LenientJson.asText(flowOnly.path(DirectVideoPracticeLoop.STATE_KEY).path("flow"))).isEqualTo("a");
    }

    @Test void onlySessionsStartedAsALoopContinueAsOne() {
        assertThat(DirectVideoPracticeLoop.applies(session(null, "", "그 외", "그 외", ""))).isTrue();
        assertThat(DirectVideoPracticeLoop.applies(session(null, "", "그 외", "그 외", "", "질문"))).isFalse();
        assertThat(DirectVideoPracticeLoop.applies(session(StructuredJson.MAPPER.createObjectNode(), "", "그 외", "그 외", "", "질문"))).isFalse();
        assertThat(DirectVideoPracticeLoop.applies(session(state("버릇: 말끝"), "", "그 외", "그 외", "", "질문"))).isTrue();
    }

    @Test void theActorMaterialSkipsWhatTheActorDidNotWrite() {
        assertThat(DirectVideoPracticeLoop.actorMaterial(session(null, ".", "그 외", "그 외", " "))).isEmpty();
        assertThat(DirectVideoPracticeLoop.actorMaterial(session(null, "문 앞", "표현", "그 외", "빨라진다")))
                .isEqualTo("## 배우가 적은 것\n이번 연습을 올리며 배우가 적은 것이다. 영상 근거가 아니다.\n"
                        + "- 상황: 문 앞\n- 막힌 곳: 표현\n- 막힌 곳 설명: 빨라진다\n\n");
        assertThat(DirectVideoPracticeLoop.actorMaterial(session(null, "", "표현", "속도", ""))).contains("- 막힌 곳: 표현 · 속도");
    }

    @Test void historyReattachesTheDesignAndOptionallyTheStatuses() {
        ObjectNode state = state("버릇: 말끝", "", "할 일: 파고들기");
        var turns = session(state, "", "그 외", "그 외", "", "첫 말", "답", "둘째 말").turns();
        List<DirectVideoModel.Message> with = DirectVideoPracticeLoop.history(turns, state, "새 답");
        assertThat(with.get(2).text()).isEqualTo("<상태>할 일: 파고들기</상태>\n둘째 말");
        assertThat(with.getLast()).isEqualTo(new DirectVideoModel.Message("user", "새 답"));
        List<DirectVideoModel.Message> without = DirectVideoPracticeLoop.history(turns, state, null, false);
        assertThat(without.get(0).text()).isEqualTo("<설계>\n버릇: 말끝\n</설계>\n<코치>\n첫 말\n</코치>");
        assertThat(without.get(2).text()).isEqualTo("둘째 말");
        assertThat(without).hasSize(3);
        assertThat(DirectVideoPracticeLoop.history(turns, null, null).get(0).text()).isEqualTo("첫 말");
    }

    @Test void theDesignIsKeptFromTheFirstReplyOnly() {
        ObjectNode state = StructuredJson.MAPPER.createObjectNode();
        DirectVideoPracticeLoop.remember(state, new CoachReplyText.Parsed("버릇: 말끝", "", "첫 말"));
        DirectVideoPracticeLoop.remember(state, new CoachReplyText.Parsed("버릇: 다른 것", "할 일: 파고들기", "둘째 말"));
        assertThat(LenientJson.asText(state.path(DirectVideoPracticeLoop.STATE_KEY).path("design"))).isEqualTo("버릇: 말끝");
        assertThat(state.path(DirectVideoPracticeLoop.STATE_KEY).path("statuses").toString()).isEqualTo("[\"\",\"할 일: 파고들기\"]");
    }

    @Test void finishingIsReadFromEitherStatusShape() {
        assertThat(DirectVideoPracticeLoop.finished(new CoachReplyText.Parsed("", "순간2 · 마무리2 · 응답 6번째", ""))).isTrue();
        assertThat(DirectVideoPracticeLoop.finished(new CoachReplyText.Parsed("", "할 일: 끝", ""))).isTrue();
        assertThat(DirectVideoPracticeLoop.finished(new CoachReplyText.Parsed("", "할 일: 파고들기", ""))).isFalse();
        assertThat(DirectVideoPracticeLoop.finished(new CoachReplyText.Parsed("", "순간1 · 파고들기", ""))).isFalse();
        assertThat(PracticeLoopRouter.action("응답 2번째 · 파고들기")).isEqualTo("파고들기");
        assertThat(PracticeLoopRouter.action("응답 2번째 · 누적 3")).isEmpty();
    }

    @Test void theNoteUsesTheActorsOwnLineReasonAndCorrections() {
        ObjectNode state = state("버릇: 소리 빠르기\n소리 빠르기: 대사가 점점 빨라진다. 특히 끝에서\n다음 테이크: [끝을 늦춘다]",
                "",
                "배우의 말: 정정\n할 일: 파고들기\n피할 것: 없음",
                "배우의 말: 답\n할 일: 마무리1",
                "배우의 말: 자기 한 줄\n다음 테이크: 지키며: 빨라짐을 지키며 끝만 늦춘다\n이번 목표: 끝 늦추기");
        CoachSessionSnapshot session = session(state, "", "그 외", "그 외", "",
                "첫 말", "그건 아니야 빠른 건 의도야", "왜 그랬나요?", "인물이 급해서 그래", "한 줄?", "나는 급한 사람이다", "좋아요");
        var note = DirectVideoPracticeLoop.note(session, 9);
        assertThat(note.title()).isEqualTo("대사가 점점 빨라진다");
        assertThat(note.kind()).isEqualTo("action");
        assertThat(note.nextTake()).isEqualTo("빨라짐을 지키며 끝만 늦춘다");
        assertThat(note.sourceRevision()).isEqualTo(9);
        assertThat(note.corrections().toString()).isEqualTo("[\"대사가 점점 빨라진다: \\\"그건 아니야 빠른 건 의도야\\\"\"]");
        assertThat(LenientJson.asText(note.summaryQuotes().get(0).path("quote"))).isEqualTo("나는 급한 사람이다");
        assertThat(LenientJson.asText(note.summaryQuotes().get(0).path("source_ref"))).isEqualTo(CoachTurns.turnId(session, 5));
        assertThat(LenientJson.asText(note.summaryQuotes().get(1).path("quote"))).isEqualTo("인물이 급해서 그래");
        DirectVideoPracticeLoop.Round round = DirectVideoPracticeLoop.round(state.path(DirectVideoPracticeLoop.STATE_KEY), session.turns());
        assertThat(round.goal()).isEqualTo("끝 늦추기");
    }

    @Test void withoutTheActorsLineTheObservedHabitOpensTheSummary() {
        String longHabit = "대사를 시작하기 전에 고개를 숙이고 숨을 오래 고른 뒤 아주 작은 소리로 첫 마디를 겨우 꺼낸다";
        ObjectNode state = state("버릇: " + longHabit + "\n이번 목표: 없음", "");
        var note = DirectVideoPracticeLoop.note(session(state, "", "그 외", "그 외", "", "첫 말"), 1);
        assertThat(note.kind()).isEqualTo("observation");
        assertThat(note.nextTake()).isNull();
        assertThat(note.title()).endsWith("…").hasSizeLessThanOrEqualTo(41);
        assertThat(LenientJson.asText(note.summaryQuotes().get(0).path("kind"))).isEqualTo("observation");
        assertThat(DirectVideoPracticeLoop.goal(state.path(DirectVideoPracticeLoop.STATE_KEY).path("statuses"), "이번 목표: 없음")).isNull();
        assertThat(DirectVideoPracticeLoop.goal(null, "이번 목표: 끝 늦추기")).isEqualTo("끝 늦추기");
        assertThat(DirectVideoPracticeLoop.closingNextTake(null)).isEmpty();
    }

    @Test void aDesignWithNothingToKeepLeavesARecordAndOnlyACutLeavesNoNote() {
        assertThat(DirectVideoPracticeLoop.note(session(null, "", "그 외", "그 외", ""), 1)).isNull();
        var record = DirectVideoPracticeLoop.note(session(state("인물: 떠나는 사람"), "", "그 외", "그 외", ""), 1);
        assertThat(record.kind()).isEqualTo("record_only");
        assertThat(record.title()).isNull();
        assertThat(record.nextTake()).isNull();
        assertThat(record.summaryQuotes()).isEmpty();
        ObjectNode cut = state("버릇: 말끝");
        DirectVideoPracticeLoop.markNotActing(cut, "뉴스");
        assertThat(DirectVideoPracticeLoop.note(session(cut, "", "그 외", "그 외", ""), 1)).isNull();
    }

    @Test void aHabitCategoryIsReplacedByItsDescriptionWhenThereIsOne() {
        assertThat(DirectVideoPracticeLoop.habit("버릇: 몸")).isEqualTo("몸");
        assertThat(DirectVideoPracticeLoop.habit("버릇: 몸\n몸: 없음")).isEqualTo("몸");
        assertThat(DirectVideoPracticeLoop.habit("버릇: 몸\n몸: 어깨가 올라간다")).isEqualTo("어깨가 올라간다");
    }

    @org.junit.jupiter.api.Test void hidesNextTakeLineWhoseClosingBracketIsMissing() {
        String raw = "<다음 테이크>담담하게 말해 봐도 좋아요.</다음 테이크\n\n사실에 짓눌리지 않고 덤덤하게 말해 봐도 좋아요.";
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.parse(raw).message())
                .isEqualTo("사실에 짓눌리지 않고 덤덤하게 말해 봐도 좋아요.");
    }

    @org.junit.jupiter.api.Test void findsMetaphorsUnlessTheActorUsedTheWordFirst() {
        var a = org.assertj.core.api.Assertions.class;
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.metaphors("\"과학의 역할이야\"에서 말이 또렷하게 꽂혀요.", ""))
                .containsExactly("꽂혀");
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.metaphors("위로가 상대에게 닿지 않고 튕겨 나갈 거예요.", "")).containsExactly("튕겨");
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.metaphors("목소리는 깊게 눌러주는 무게감이 있어요.", "")).containsExactly("무게");
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.metaphors("사실의 무게에 짓눌리지 않고 말해 봐도 좋아요.", "무게를 견디는것도 없어")).isEmpty();
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.metaphors("\"가지 마\"에서 목소리가 커져요. 그때 상대한테 뭘 하려고 했어요?", "")).isEmpty();
    }

    @org.junit.jupiter.api.Test void findsRepeatedFeedbackLines() {
        String before = "\"생활이 진실하게\"에서 들뜬 모습은 또렷해요. 아쉬운 건 \"아빤 꿈을 크게\"부터 상대가 아니라 계속 허공만 보며 말하는 거예요. 다음엔 상대가 내 말을 믿는지 보면서 들려줘 봐도 좋아요.";
        String again = "미안해요, 제가 놓쳤어요.\n\"생활이 진실하게\"에서 들뜬 모습은 또렷해요. 아쉬운 건 \"아빤 꿈을 크게\"부터 상대가 아니라 계속 허공만 보며 말하는 거예요.";
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.repeatedLines(again, java.util.List.of(before))).hasSize(2);
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.repeatedLines("\"불러줄게\"에서 상대를 챙기는 흐름은 또렷해요. 아쉬운 건 끝에서 혼자 신나게 끝내는 거예요.",
                java.util.List.of(before))).isEmpty();
    }

    @org.junit.jupiter.api.Test void findsARepeatedQuestion() {
        var earlier = java.util.List.of("아, 그럼 그 장면에서 기록관에게 메데이아로서 하려던 건 뭐였어요?");
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.repeatedQuestion(
                "아, 그럼 그 장면에서 기록관에게 메데이아로서 하려던 건 뭐였어요?", earlier)).isNotEmpty();
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.repeatedQuestion(
                "\"40%는 좀\"과 사과할 때 태도가 비슷해서요.\n선배한테서 결국 뭘 얻어내고 싶었어요?",
                java.util.List.of("\"죄송합니다\" 할 때도 대사에 집중했어요.\n이 장면에서 선배한테 결국 뭘 얻어내고 싶었어요?"))).isNotEmpty();
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.repeatedQuestion(
                "그걸 위해 장면 내내 기록관한테 뭘 해 볼래요?", earlier)).isEmpty();
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.repeatedQuestion("질문 없는 말이에요.", earlier)).isEmpty();
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.repeatedQuestion("아, 그럼 이 장면에선 스스로에게 무엇을 하려고 했어요?",
                java.util.List.of("아, 그럼 그 장면에서 인물은 스스로 무엇을 하려고 했어요?"))).isNotEmpty();
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.repeatedQuestion("상대가 어떤 표정을 짓길 원했어요?",
                java.util.List.of("상대가 어떻게 반응하길 바랐어요?"))).isEmpty();
    }

    @org.junit.jupiter.api.Test void findsAQuestionRepeatedFromEarlyInTheConversation() {
        // 2026-10-21 운영: 정리 단계에서 다섯 말 앞의 질문을 그대로 다시 물었다.
        String early = "\"언제부터 예뻐 보였어?\" 뒤에도, \"질문을 질문으로 받네\"에서도 바로 다음 말을 이어가요. 그때 살짝 당황한 상대를 보고 있었나요?";
        var earlier = java.util.List.of(
                "이 장면에서 상대는 어디서 어떤 얼굴로 듣고 있었어요?",
                early,
                "네. 상대의 눈이 흔들리는지, 대답하려는지 중 장면 내내 뭘 살피면 좋을까요?",
                "네. 상대의 눈빛이나 표정 중 무엇이 변하는 걸 봐야 내 마음이 전해졌다고 느낄까요?",
                "상대의 눈빛이 흔들리는 걸 보고 싶어요, 확신에 차길 바라요?",
                "상대의 눈에 확신이 생기는지 끝까지 살피며 말하는 걸로 봤어요. 맞아요?");
        org.assertj.core.api.Assertions.assertThat(CoachReplyText.repeatedQuestion(early.replace("\"", ""), earlier))
                .isEqualTo("그때 살짝 당황한 상대를 보고 있었나요?");
    }

    @Test void conflictingLanguageRequestsKeepThePriorityForEachScreen() {
        for (String text : List.of("한국어로 또는 영어로 답해 줘", "in English or in Korean")) {
            OutputLanguage.runAs(Locale.KOREAN, () -> assertThat(DirectVideoPracticeLoop.replyLanguage(null, text)).isNull());
            OutputLanguage.runAs(Locale.ENGLISH, () ->
                    assertThat(DirectVideoPracticeLoop.replyLanguage(null, text)).isEqualTo(Locale.ENGLISH));
            OutputLanguage.runAs(Locale.JAPANESE, () ->
                    assertThat(DirectVideoPracticeLoop.replyLanguage(null, text)).isEqualTo(Locale.JAPANESE));
        }
    }

    @Test void anEnglishScreenStillGetsKoreanRepliesWhenTheActorWritesKorean() {
        // 2026-10-15 00:12 운영(자문, 영어 화면): 배우는 내내 한국어로 답했는데 코치는 영어로 답했다.
        OutputLanguage.runAs(Locale.ENGLISH, () -> {
            assertThat(DirectVideoPracticeLoop.replyLanguage(null, "폭발하는 씬이라서")).as("한국어 답이면 한국어").isNull();
            assertThat(DirectVideoPracticeLoop.replyLanguage(null, "I wanted to shift the mood there")).isEqualTo(java.util.Locale.ENGLISH);
            assertThat(DirectVideoPracticeLoop.replyLanguage(null, null)).as("배우 말이 아직 없으면 화면 언어").isEqualTo(java.util.Locale.ENGLISH);
            assertThat(DirectVideoPracticeLoop.replyLanguage(null, "그만")).as("종료 말만으로는 바꾸지 않는다").isEqualTo(java.util.Locale.ENGLISH);
            assertThat(DirectVideoPracticeLoop.replyLanguage(null, "영어로 해 줘")).isEqualTo(java.util.Locale.ENGLISH);
        });
    }

    @Test void advisorTasksDropTheTrailingHowAbout() {
        assertThat(DirectVideoPrompts.withoutHowAbout("하나씩 따져 봐도 좋을 것 같아요. 어때요?\")")).isEqualTo("하나씩 따져 봐도 좋을 것 같아요.\")");
        assertThat(DirectVideoPrompts.withoutHowAbout(DirectVideoPrompts.practiceLoopTask(PracticeLoopRouter.PROPOSE, null))).doesNotContain("어때요?");
    }

    @Test void talkNotesUseTheWrapTakeAndNeverSuggestNone() {
        // 10/26 운영: 첫 질문 뒤 바로 그만 — 설계의 "다음 테이크: 없음"이 노트 제안으로 남았다.
        String talkDesign = "입력: 영상 없음 (말로 하는 코칭)\n장면: 모름 | 모름 | 모름\n대사 시간: 없음\n다음 테이크: 없음";
        ObjectNode stopped = state(talkDesign, "", "목적: character\n배우의 말: 그만\n단계: view\n할 일: 끝\n다음 테이크: 없음");
        var stoppedNote = DirectVideoPracticeLoop.note(session(stopped, "", "그 외", "그 외", "", "첫 말", "그만"), 1);
        assertThat(stoppedNote.kind()).isEqualTo("record_only");
        assertThat(stoppedNote.nextTake()).isNull();
        assertThat(stoppedNote.summaryQuotes()).as("그만하겠다는 말은 요약이 아니다").isEmpty();
        // 10/25 운영 afedbad8: 막힌 곳 풀기 정리에서 제안을 정했는데 설계에 다음 테이크 줄이 없어 빈 노트가 됐다.
        String stuckDesign = "입력: 영상 없음 (말로 하는 코칭)\n장면: 모름 | 모름 | 모름\n대사 시간: 없음";
        ObjectNode wrapped = state(stuckDesign, "",
                "목적: stuck\n배우의 말: 답\n단계: line\n할 일: line\n다음 테이크: 없음",
                "목적: stuck\n배우의 말: 답\n단계: wrap\n할 일: 정리하기\n다음 테이크: 뜸을 들이며 분위기를 띄우기");
        var note = DirectVideoPracticeLoop.note(session(wrapped, "", "그 외", "그 외", "", "첫 말", "대사", "물음", "톤"), 2);
        assertThat(note.kind()).isEqualTo("action");
        assertThat(note.nextTake()).isEqualTo("뜸을 들이며 분위기를 띄우기");
        assertThat(note.title()).isNull();
        assertThat(DirectVideoPracticeLoop.noneAsBlank(" 없음 ")).isEmpty();
        assertThat(DirectVideoPracticeLoop.noneAsBlank("끝을 늦춘다")).isEqualTo("끝을 늦춘다");
    }

    @Test void purposeNotesQuoteTheCharacterCardTheActorFilled() {
        // SOMA-1051: 말로 인물 이해하기 노트의 요약이 기본 문구뿐이었다 — 인용은 영상 루프 분류만 읽었다.
        String talkDesign = "입력: 영상 없음 (말로 하는 코칭)\n장면: 모름 | 모름 | 모름\n다음 테이크: 없음";
        ObjectNode state = state(talkDesign, "",
                "목적: character\n배우의 말: 버튼\n단계: cell\n할 일: cell\n다음 테이크: 없음",
                "목적: character\n배우의 말: 답\n단계: wrap\n할 일: 정리하기\n다음 테이크: 의심받을 때 더 당당하게 몰아붙이기");
        ArrayNode cells = state.putObject(PurposeLoop.STATE_KEY)
                .putObject("character_card").putArray("cells");
        cells.addObject().put("key", "who").put("label", "누구").put("value", "속을 감추는 사람").put("source", "내 말");
        cells.addObject().put("key", "before").put("label", "직전 상황").put("value", "들킬 뻔했다").put("source", "대본");
        cells.addObject().put("key", "want").put("label", "바라는 것").put("value", "상대를 안심시키기").put("source", "같이 찾음");
        cells.addObject().put("key", "obstacle").put("label", "막는 것").put("value", "떨리는 손").put("source", "영상");
        CoachSessionSnapshot session = session(state, "", "그 외", "그 외", "",
                "어떤 사람으로 봤어요?", "속을 감추는 사람 같아요", "무엇을 바라요?", "안심시키고 싶어요", "정리할게요");
        var quotes = DirectVideoPracticeLoop.note(session, 3).summaryQuotes();
        assertThat(quotes).hasSize(2);
        assertThat(LenientJson.asText(quotes.get(0).path("quote"))).isEqualTo("바라는 것: 상대를 안심시키기");
        assertThat(LenientJson.asText(quotes.get(0).path("kind"))).isEqualTo("actor");
        assertThat(LenientJson.asText(quotes.get(0).path("source_ref"))).as("값이 든 배우 턴이 없으면 마지막 코치 턴")
                .isEqualTo(CoachTurns.turnId(session, 4));
        assertThat(LenientJson.asText(quotes.get(1).path("quote"))).isEqualTo("누구: 속을 감추는 사람");
        assertThat(LenientJson.asText(quotes.get(1).path("source_ref"))).isEqualTo(CoachTurns.turnId(session, 1));
    }

    @Test void otherPurposeNotesQuoteTheActorsStepAnswers() {
        String stuckDesign = "입력: 영상 없음 (말로 하는 코칭)\n장면: 모름 | 모름 | 모름";
        ObjectNode state = state(stuckDesign, "",
                "목적: stuck\n배우의 말: 답\n단계: line\n할 일: line\n다음 테이크: 없음",
                "목적: stuck\n배우의 말: 답\n단계: method\n할 일: method\n다음 테이크: 없음",
                "목적: stuck\n배우의 말: 답\n단계: wrap\n할 일: 정리하기\n다음 테이크: 뜸을 들이며 분위기를 띄우기");
        ObjectNode answers = state.putObject(PurposeLoop.STATE_KEY).putObject("answers");
        answers.put("reason", "끝에서 힘이 빠져요");
        answers.put("line", PurposeRouter.DONT_KNOW);
        answers.put("method", "몰라요");
        answers.put("wrap", "다음엔 뭐 해요?");
        CoachSessionSnapshot session = session(state, "", "그 외", "그 외", "",
                "어떻게 막혔어요?", "끝에서 힘이 빠져요", "어느 대사요?", PurposeRouter.DONT_KNOW, "방법은요?", "몰라요", "정리");
        var quotes = DirectVideoPracticeLoop.note(session, 4).summaryQuotes();
        assertThat(quotes).hasSize(1);
        assertThat(LenientJson.asText(quotes.get(0).path("quote"))).isEqualTo("끝에서 힘이 빠져요");
        assertThat(LenientJson.asText(quotes.get(0).path("kind"))).isEqualTo("actor");
        assertThat(LenientJson.asText(quotes.get(0).path("source_ref"))).isEqualTo(CoachTurns.turnId(session, 1));
    }

    @Test void purposeNotesWithoutCardOrAnswersQuoteTheActorsLastWords() {
        String stuckDesign = "입력: 영상 없음 (말로 하는 코칭)\n장면: 모름 | 모름 | 모름";
        ObjectNode state = state(stuckDesign, "", "목적: stuck\n배우의 말: 답\n단계: wrap\n할 일: 정리하기\n다음 테이크: 뜸 들이기");
        state.putObject(PurposeLoop.STATE_KEY).put("purpose", "stuck");
        CoachSessionSnapshot session = session(state, "", "그 외", "그 외", "", "첫 말", "톤이요", "그럼 해 봐요", "잘 모르겠어요");
        var quotes = DirectVideoPracticeLoop.note(session, 2).summaryQuotes();
        assertThat(quotes).as("모르겠다는 말은 건너뛴다").hasSize(1);
        assertThat(LenientJson.asText(quotes.get(0).path("quote"))).isEqualTo("톤이요");
        assertThat(LenientJson.asText(quotes.get(0).path("kind"))).isEqualTo("actor");
        assertThat(LenientJson.asText(quotes.get(0).path("source_ref"))).isEqualTo(CoachTurns.turnId(session, 1));
    }

    @Test void theLoopHistoryIsReadOnceFromTheStateWithBlanksForMissingOrNonTextStatuses() throws Exception {
        assertThat(DirectVideoPracticeLoop.history(null)).isEqualTo(LoopHistory.EMPTY);
        var missing = DirectVideoPracticeLoop.history(StructuredJson.MAPPER.createObjectNode().path(DirectVideoPracticeLoop.STATE_KEY));
        assertThat(missing.statuses()).isEmpty();
        assertThat(missing.resumedAt()).isEqualTo(-1);
        assertThat(DirectVideoPracticeLoop.history(StructuredJson.MAPPER.readTree("{\"statuses\":\"할 일: 찾기\"}")).statuses())
                .as("배열이 아니면 상태 칸이 없다").isEmpty();
        var loop = StructuredJson.MAPPER.readTree("{\"statuses\":[\"\",\"할 일: 찾기\",{\"할 일\":\"정리하기\"}],\"resumed_at\":\"2\"}");
        var history = DirectVideoPracticeLoop.history(loop);
        assertThat(history.statuses()).containsExactly("", "할 일: 찾기", "");
        assertThat(history.status(1)).isEqualTo("할 일: 찾기");
        assertThat(history.status(3)).as("없는 차례는 빈 칸").isEmpty();
        assertThat(history.status(-1)).isEmpty();
        assertThat(history.resumedAt()).isEqualTo(2);
    }
}
