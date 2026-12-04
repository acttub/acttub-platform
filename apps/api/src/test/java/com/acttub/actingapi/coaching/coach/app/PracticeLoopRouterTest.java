package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.*;

import java.util.List;
import java.util.Locale;

import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Before;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Classified;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Kind;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Tally;
import org.junit.jupiter.api.Test;
import com.acttub.actingapi.coaching.coach.domain.CoachReplyText;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter;
import com.acttub.actingapi.coaching.coach.domain.LoopHistory;

/** 연습 루프 둘째 응답부터의 분기는 코드가 정한다. 마무리 응답은 없고, 끝낼 때는 코치 AI 없이 닫는다. */
class PracticeLoopRouterTest {

    static Before before(int reply, String lastDoing, Kind lastKind, int habit, int point, int method) {
        return new Before(reply, lastDoing, lastKind, new Tally(habit, point, method), List.of(), false, false, false, false);
    }

    /** 분류 AI 없이 코드가 고른 분류로 할 일 표를 탄다. */
    static String route(Kind kind, Before b) {
        return route(kind, b, 0);
    }

    static String route(Kind kind, Before b, int stayed) {
        return PracticeLoopRouter.route(code(kind), b, stayed);
    }

    static PracticeLoopRouter.Classified code(Kind kind) {
        return new PracticeLoopRouter.Classified(kind, false, "code");
    }

    static Before at(int stage, int reply, String lastDoing, Kind lastKind) {
        return new Before(reply, lastDoing, lastKind, new Tally(0, 0, 0), List.of(), false, false, false, false, stage);
    }

    @Test void aMisunderstoodQuestionIsAskedAgainDifferentlyWithoutMovingTheStep() {
        var b = at(2, 2, "비추기", null);
        assertThat(route(Kind.MISSED, b)).isEqualTo(PracticeLoopRouter.REASK);
        assertThat(PracticeLoopRouter.stageAfter(PracticeLoopRouter.REASK, b)).isEqualTo(2);
        assertThat(PracticeLoopRouter.answerField(Kind.MISSED, b)).as("엇나간 답은 첫 답으로 적지 않는다").isNull();
        assertThat(PracticeLoopRouter.stageLine(PracticeLoopRouter.REASK, b)).startsWith("1/4 첫 질문");
        assertThat(route(Kind.MISSED, at(2, 3, PracticeLoopRouter.REASK, Kind.MISSED), 1)).as("또 엇나가면 보기 둘로").isEqualTo(PracticeLoopRouter.EASY);
        assertThat(PracticeLoopRouter.classify(List.of("missed")).kind()).isEqualTo(Kind.MISSED);
        assertThat(DirectVideoPrompts.practiceLoopTask(PracticeLoopRouter.REASK, null)).startsWith("역할:");
    }

    @Test void theRootProblemPicksItsOwnPathFile() {
        assertThat(DirectVideoPrompts.practiceLoopRoot("2. 목적성이 안 보인다", null)).contains("목적성이 안 보인다", "1단계", "4단계");
        assertThat(DirectVideoPrompts.practiceLoopRoot("3 캐릭터에 대한 이해가 잘못됐다", null)).contains("캐릭터에 대한 이해");
        assertThat(DirectVideoPrompts.practiceLoopRoot("집중을 못 하고 있다", null)).contains("집중을 못 하고 있다");
        assertThat(DirectVideoPrompts.practiceLoopRoot("4", java.util.Locale.ENGLISH)).contains("not believing the situation");
        assertThat(DirectVideoPrompts.practiceLoopRoot("5. 관계가 안 보인다", null)).contains("관계가 안 보인다");
        assertThat(DirectVideoPrompts.practiceLoopRoot("", null)).isEmpty();
        assertThat(DirectVideoPrompts.practiceLoopRoot("모르는 값", null)).isEmpty();
        assertThat(DirectVideoPrompts.practiceLoop()).contains("근본 문제: [", "확인할 대사: [", "이 장면에서 [인물]은 [상대]한테서 결국 뭘 얻어 내고 싶었어요?");
    }

    @Test void feedbackRequestsAreEvaluationsAndGetALongerAnswer() {
        // 10/12 시험 세트 d227c8d4·72d19868: "피드백 해주세요", "아니 피드백을 해달라고"에 한 구절 + 질문만 받았다.
        assertThat(PracticeLoopRouter.classify(List.of("not_yet", "evaluation")).kind()).isEqualTo(Kind.EVALUATION);
        assertThat(route(Kind.EVALUATION, at(2, 3, "짚어주기", Kind.EVALUATION))).isEqualTo("짚어주기");
        assertThat(DirectVideoPrompts.practiceLoopTask("짚어주기", null)).contains("피드백 틀", "110자");
        assertThat(DirectVideoPrompts.practiceLoopTask("답하기", null)).contains("100자");
        assertThat(DirectVideoPrompts.EXPLAIN_REPLY).isGreaterThan(DirectVideoPrompts.LONG_REPLY);
    }

    @Test void findingStepWrapsUpOnlyWhenTheActorDecidedAnAction() {
        // 2026-10-11 운영 11:11·11:32·01:10: 고민 중·이해 안 됨·전제 반박·피드백 요청도 answered라 바로 정리로 넘어갔다.
        var find = at(4, 5, PracticeLoopRouter.FIND, Kind.ANSWER);
        var torn = PracticeLoopRouter.classify(List.of("answered"));
        assertThat(torn.decided()).isFalse();
        assertThat(PracticeLoopRouter.route(torn, find, 0)).as("고민 중이면 바꿔 묻는다").isEqualTo(PracticeLoopRouter.REASK);
        assertThat(PracticeLoopRouter.route(torn, find, 1)).as("또 못 정하면 같은 걸 다시 묻지 않고 정리에서 코치가 행동을 준다").isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouter.route(torn, find, 2)).isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouter.route(torn, at(4, 8, PracticeLoopRouter.PROPOSE, Kind.ANSWER), 3))
                .as("제안 뒤에는 정리로 간다(끝없이 머물지 않는다)").isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouter.route(PracticeLoopRouter.classify(List.of("answered", "question")), find, 0))
                .as("헷갈려 물으면 먼저 답하고 머문다").isEqualTo("답하기");
        assertThat(PracticeLoopRouter.route(PracticeLoopRouter.classify(List.of("answered", "evaluation")), find, 0))
                .as("피드백을 달라면 판단을 주고 머문다").isEqualTo("짚어주기");
        assertThat(PracticeLoopRouter.stageAfter("짚어주기", find)).isEqualTo(4);
        assertThat(PracticeLoopRouter.route(PracticeLoopRouter.classify(List.of("answered", "method")), find, 0))
                .as("방법을 물으면 정리에서 행동을 준다").isEqualTo(PracticeLoopRouter.WRAP_UP);
        var decided = PracticeLoopRouter.classify(List.of("answered", "decided"));
        assertThat(PracticeLoopRouter.route(decided, find, 0)).isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouter.answerField(decided, find)).isEqualTo("찾은 대안");
        assertThat(PracticeLoopRouter.answerField(torn, find)).as("정하지 않은 말은 찾은 대안으로 남기지 않는다").isNull();
        assertThat(PracticeLoopRouter.route(torn, at(3, 4, PracticeLoopRouter.GAP, Kind.ANSWER), 0)).as("문턱은 4단계에만").isEqualTo(PracticeLoopRouter.FIND);
        assertThat(PracticeLoopRouter.answerField(torn, at(3, 4, PracticeLoopRouter.GAP, Kind.ANSWER))).isEqualTo("알아챈 것");
        assertThat(route(Kind.ANSWER, find)).as("판단이 없는 분류(버튼·실패)는 예전처럼 정리").isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouter.SIGNALS).contains("decided", "ack");
        assertThat(DirectVideoPrompts.practiceLoopClassifier()).contains("decided:", "ack:");
    }

    @Test void whyQuestionsAreAnsweredBeforeCorrectionsOrTheStep() {
        var why = PracticeLoopRouter.classify(List.of("answered", "correction", "why"));
        assertThat(why.kind()).as("근거를 물으면 정정보다 먼저 답한다").isEqualTo(Kind.QUESTION);
        assertThat(why.respond()).isEqualTo(PracticeLoopRouter.WHY);
        var gap = at(3, 3, PracticeLoopRouter.GAP, Kind.ANSWER);
        assertThat(PracticeLoopRouter.route(why, gap, 0)).as("정리로 건너뛰지 않고 답한다").isEqualTo("답하기");
        var afterWrap = at(4, 6, PracticeLoopRouter.WRAP_UP, Kind.ANSWER);
        assertThat(PracticeLoopRouter.forRouting(why, afterWrap).respond()).isEqualTo(PracticeLoopRouter.WHY);
        var proposed = at(3, 5, PracticeLoopRouter.PROPOSE, Kind.SHORT);
        assertThat(route(Kind.QUESTION, proposed)).as("제안 뒤 물음에도 먼저 답한다").isEqualTo("답하기");
        assertThat(DirectVideoPrompts.practiceLoopClassifier()).contains("- why:");
        assertThat(DirectVideoCoach.agreeable(Kind.PUSHBACK)).isFalse();
        assertThat(DirectVideoCoach.agreeable(Kind.ANSWER)).isTrue();
        assertThat(DirectVideoCoach.asksForAnother("다른 피드백은")).isTrue();
        assertThat(DirectVideoCoach.asksForAnother("또 다른건")).isTrue();
        assertThat(DirectVideoCoach.asksForAnother("지금 연기는 괜찮았어 ??")).isFalse();
    }

    @Test void stayingInTheSameStepChangesHowTheCoachAsksEachTime() throws Exception {
        var b = at(2, 2, "비추기", null);
        assertThat(route(Kind.MISSED, b, 0)).isEqualTo(PracticeLoopRouter.REASK);
        assertThat(route(Kind.MISSED, b, 1)).isEqualTo(PracticeLoopRouter.EASY);
        assertThat(route(Kind.MISSED, b, 2)).as("두 번 머물렀으면 코치가 답을 제안").isEqualTo(PracticeLoopRouter.PROPOSE);
        assertThat(route(Kind.SHORT, b, 0)).isEqualTo(PracticeLoopRouter.EASY);
        assertThat(route(Kind.SHORT, b, 1)).isEqualTo(PracticeLoopRouter.PROPOSE);
        assertThat(route(Kind.QUESTION, b, 2)).as("물음은 몇 번째든 답한다").isEqualTo("답하기");
        assertThat(route(Kind.EVALUATION, b, 2)).as("피드백 요청도 몇 번째든 답한다").isEqualTo("짚어주기");
        var proposed = at(2, 5, PracticeLoopRouter.PROPOSE, Kind.SHORT);
        assertThat(route(Kind.SHORT, proposed, 3)).as("제안을 받으면 다음 단계").isEqualTo(PracticeLoopRouter.GAP);
        var loop = new LoopHistory(List.of("", "할 일: 다시 묻기", "할 일: 쉽게 묻기"), -1);
        assertThat(PracticeLoopRouter.stayed(loop, 3)).isEqualTo(2);
        var moved = new LoopHistory(List.of("", "할 일: 다시 묻기", "할 일: 어긋남 보기"), -1);
        assertThat(PracticeLoopRouter.stayed(moved, 3)).isEqualTo(0);
        assertThat(DirectVideoPrompts.practiceLoopTask(PracticeLoopRouter.PROPOSE, null)).startsWith("역할:");
    }

    @Test void everyActionTheRouterCanPickHasItsOwnSituationFileInBothLanguages() {
        for (String doing : List.of(PracticeLoopRouter.WANT, PracticeLoopRouter.GAP, PracticeLoopRouter.FIND, PracticeLoopRouter.EASY, PracticeLoopRouter.REASK, PracticeLoopRouter.PROPOSE,
                PracticeLoopRouter.WRAP_UP, "짚어주기", "짚어주기(다른 쪽)", "내려놓기", "답하기")) {
            assertThat(DirectVideoPrompts.practiceLoopTask(doing, null)).as(doing).startsWith("역할:").contains("이번 목표:", "도움이 되는 말:", "피할 말:", "좋은 예");
            assertThat(DirectVideoPrompts.practiceLoopTask(doing, Locale.ENGLISH)).as(doing + " en").isNotBlank();
        }
        assertThat(DirectVideoPrompts.practiceLoopTask(PracticeLoopRouter.WRAP_UP, null)).contains("<다음 테이크>");
        assertThatThrownBy(() -> DirectVideoPrompts.practiceLoopTask("없는 일", null)).isInstanceOf(IllegalStateException.class);
    }

    @Test void theInstructionCarriesOnlyTheSituationNotTheActionNameOrCounts() {
        String task = DirectVideoPrompts.practiceLoopTask("짚어주기", null);
        String text = PracticeLoopRouter.instruction(null, "짚어주기", List.of("고개를 크게 돌림"), "화면·음성", "확인됨", task, null, List.of());
        assertThat(text).startsWith("[이번 응답]\n역할:").contains("이번 목표:", "모양:", "좋은 예", "다시 꺼내지 않을 것: 고개를 크게 돌림",
                "관찰 근거: 화면·음성", "대사 확인: 확인됨")
                .doesNotContain("할 일:", "배우의 말:", "지금까지:", "쓰는 법:", "- 짚어주기:");
        var classified = new Classified(Kind.SELF_LINE, false, "model");
        String status = PracticeLoopRouter.status("화면·음성", "확인됨", classified, before(6, "이어보기", Kind.ANSWER, 3, 0, 0), PracticeLoopRouter.END, null, List.of(), "", false, null);
        assertThat(PracticeLoopRouter.statusField(status, "할 일")).isEqualTo("끝");
        assertThat(PracticeLoopRouter.statusField(status, "배우의 말")).isEqualTo("자기 한 줄");
        assertThat(DirectVideoPracticeLoop.finished(new CoachReplyText.Parsed("", status, "x"))).isTrue();
    }

    @Test void aCorrectedLineIsRememberedForTheRestOfTheTalk() {
        // 2026-10-13 18:59 운영: "그건 교수 흉내 부분이야" 뒤에도 정리가 같은 대사를 세 번 썼다.
        var fix = PracticeLoopRouter.classify(List.of("answered", "correction", "line_fix", "want"));
        assertThat(fix.kind()).isEqualTo(Kind.CORRECTION);
        assertThat(fix.lineFix()).isTrue();
        assertThat(fix.want()).as("정정과 함께 붙은 바람도 남는다").isTrue();
        var wrapped = at(5, 10, PracticeLoopRouter.WRAP_UP, Kind.ANSWER);
        var asked = PracticeLoopRouter.forRouting(PracticeLoopRouter.classify(List.of("answered", "question", "line_fix")), wrapped);
        assertThat(asked.kind()).isEqualTo(Kind.QUESTION);
        assertThat(asked.lineFix()).as("정리 뒤 물음으로 바꿔도 표시는 남는다").isTrue();
        String status = PracticeLoopRouter.status("", "", fix, wrapped, "답하기", null, List.of(), "", true, "그건 흉내 내는 부분이야");
        var loop = new LoopHistory(List.of("할 일: 비추기", status, "할 일: 답하기"), -1);
        assertThat(PracticeLoopRouter.lineFixed(loop, 3)).isTrue();
        assertThat(PracticeLoopRouter.lineFixed(loop, 1)).isFalse();
        assertThat(PracticeLoopRouter.SIGNALS).contains("want", "line_fix");
        assertThat(DirectVideoPrompts.practiceLoopClassifier()).contains("want:", "line_fix:");
    }
}
