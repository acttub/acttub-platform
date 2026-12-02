package com.acttub.actingapi.coaching.coach.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Before;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Kind;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Tally;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 무료 코칭은 배우 답 7번까지(SOMA-1131). 배우 답 7번 = 코치 응답 8번째(시작 응답 포함)에서 닫힌다. 6번째 답부터 정리하고,
 * 7번째 답에 대한 코치 말이 마지막이며 서버가 고정 한 줄을 붙인다. Pro·유예·한도 꺼짐은 지금 그대로(24·9)다.
 */
class FreeCoachReplyLimitTest {
    /** 무료 회원의 코치 응답 상한(시작 포함). */
    static final int FREE_CAP = 8;

    static Before free(int reply, String lastDoing, int stage) {
        return new Before(reply, lastDoing, Kind.ANSWER, new Tally(0, 0, 0), List.of(), false, false, false, false, stage, ReplyBudget.threeLayers(FREE_CAP));
    }

    static Before pro(int reply, String lastDoing, int stage) {
        return new Before(reply, lastDoing, Kind.ANSWER, new Tally(0, 0, 0), List.of(), false, false, false, false, stage);
    }

    /** 코치 응답 7번(시작 포함)의 상태 칸. 마지막 둘은 {@code sixth}·{@code seventh}(빈 문자열이면 그 칸 없음). */
    static LoopHistory sevenStatuses(String sixth, String seventh) {
        var statuses = new java.util.ArrayList<String>();
        statuses.add("");
        for (String doing : List.of(PracticeLoopRouter.WANT, PracticeLoopRouter.GAP, PracticeLoopRouter.FIND, PracticeLoopRouter.PROPOSE)) {
            statuses.add("할 일: " + doing);
        }
        statuses.add(sixth);
        statuses.add(seventh);
        return new LoopHistory(statuses, -1);
    }

    @Test
    @DisplayName("무료 6번째 답(코치 응답 7번째)부터는 물음이 와도 새 질문 없이 정리한다")
    void theSixthFreeAnswerWrapsUp() throws Exception {
        var loop = new LoopHistory(List.of(""), -1);
        Before sixth = PracticeLoopRouter.before(loop, 6, ReplyBudget.threeLayers(FREE_CAP));
        assertThat(sixth.reply()).as("배우 6번째 답에 대한 응답은 코치 응답 7번째").isEqualTo(7);
        assertThat(sixth.freeCapped()).isTrue();
        assertThat(PracticeLoopRouter.before(loop, 6).freeCapped()).as("기본은 상한 24").isFalse();
        assertThat(PracticeLoopRouterTest.route(Kind.ANSWER, free(7, PracticeLoopRouter.GAP, 3))).isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouterTest.route(Kind.QUESTION, free(7, PracticeLoopRouter.GAP, 3))).isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouterTest.route(Kind.ANSWER, free(6, PracticeLoopRouter.GAP, 3)))
                .as("5번째 답까지는 평소 단계대로").isEqualTo(PracticeLoopRouter.FIND);
        assertThat(PracticeLoopRouterTest.route(Kind.ANSWER, pro(7, PracticeLoopRouter.GAP, 3)))
                .as("Pro 는 같은 자리에서 정리하지 않는다").isEqualTo(PracticeLoopRouter.FIND);
    }

    @Test
    @DisplayName("아직 정리하지 않은 무료 7번째 답(코치 응답 8번째)은 코치 AI 없이 닫지 않고 정리하며 닫는다 — 그만은 그대로 닫는다")
    void theSeventhFreeAnswerIsTheModelsClosingWrapUp() {
        Before seventh = free(FREE_CAP, PracticeLoopRouter.FIND, 4);
        assertThat(seventh.wrapped()).isFalse();
        assertThat(PracticeLoopRouterTest.route(Kind.ANSWER, seventh)).isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouterTest.route(Kind.SHORT, seventh)).isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouterTest.route(Kind.QUESTION, seventh)).isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouterTest.route(Kind.STOP, seventh)).isEqualTo(PracticeLoopRouter.END);
        assertThat(PracticeLoopRouter.closesNext(PracticeLoopRouterTest.code(Kind.QUESTION), seventh))
                .as("상한 응답 뒤에 받아 줄 차례는 없다").isFalse();
        assertThat(PracticeLoopRouter.routeAlready(PracticeLoopRouterTest.code(Kind.ANSWER), seventh, PracticeLoopRouter.WRAP_UP, false, false))
                .isEqualTo(PracticeLoopRouter.WRAP_UP);
        Before proAtLimit = pro(ReplyBudget.THREE_LAYERS, PracticeLoopRouter.WRAP_UP, 4);
        assertThat(PracticeLoopRouterTest.route(Kind.ANSWER, proAtLimit)).as("Pro 상한(24)은 지금처럼 코치 AI 없이 닫는다")
                .isEqualTo(PracticeLoopRouter.END);
        assertThat(PracticeLoopRouter.routeAlready(PracticeLoopRouterTest.code(Kind.ANSWER), proAtLimit, "답하기", false, false))
                .isEqualTo(PracticeLoopRouter.END);
    }

    @Test
    @DisplayName("정리 → 답하기 → 무료 상한(11/24 dev 재현): 마지막 응답은 정리를 되풀이하지 않고 마지막 한마디로 받아 준다")
    void afterAWrapUpAndAnAnswerTheFreeLastReplyDoesNotWrapAgain() throws Exception {
        LoopHistory loop = sevenStatuses("할 일: 정리하기\n단계: 4", "할 일: 답하기\n다음에 닫기: 예");
        Before last = PracticeLoopRouter.before(loop, 7, ReplyBudget.threeLayers(FREE_CAP));
        assertThat(last.reply()).isEqualTo(FREE_CAP);
        assertThat(last.lastDoing()).isEqualTo("답하기");
        assertThat(last.wrapped()).as("정리 뒤 답하기가 끼어 있어도 이력에서 정리를 본다").isTrue();
        assertThat(last.freeLast()).isTrue();
        for (Kind kind : List.of(Kind.ANSWER, Kind.SHORT, Kind.QUESTION, Kind.METHOD)) {
            assertThat(PracticeLoopRouterTest.route(kind, last)).as(kind.name()).isEqualTo("답하기");
            assertThat(PracticeLoopRouter.closesNext(PracticeLoopRouterTest.code(kind), last))
                    .as("마지막 한마디 지시(lastWordLine)가 붙는다: " + kind.name()).isTrue();
        }
        assertThat(PracticeLoopRouterTest.route(Kind.EVALUATION, last)).isEqualTo("짚어주기");
        assertThat(PracticeLoopRouterTest.route(Kind.CORRECTION, last)).as("마지막 말이라 배우 해석을 되묻지 않는다").isEqualTo("답하기");
        assertThat(PracticeLoopRouterTest.route(Kind.STOP, last)).isEqualTo(PracticeLoopRouter.END);
        assertThat(PracticeLoopRouter.closesNext(PracticeLoopRouterTest.code(Kind.STOP), last)).isFalse();
        assertThat(PracticeLoopRouter.routeAlready(PracticeLoopRouterTest.code(Kind.ANSWER), last, "답하기", false, false))
                .isEqualTo("답하기");
    }

    @Test
    @DisplayName("직전에 정리했거나, 정리 뒤 다음에 닫기 표시 없이 답했어도 무료 마지막 응답은 정리하지 않는다")
    void anyEarlierWrapUpKeepsTheFreeLastReplyFromWrappingAgain() throws Exception {
        Before justWrapped = PracticeLoopRouter.before(sevenStatuses("할 일: 답하기", "할 일: 정리하기\n단계: 4"), 7, ReplyBudget.threeLayers(FREE_CAP));
        assertThat(PracticeLoopRouterTest.route(Kind.ANSWER, justWrapped)).isEqualTo("답하기");
        assertThat(PracticeLoopRouter.closesNext(PracticeLoopRouterTest.code(Kind.ANSWER), justWrapped)).isTrue();
        Before answeredAfter = PracticeLoopRouter.before(sevenStatuses("할 일: 정리하기\n단계: 4", "할 일: 답하기"), 7, ReplyBudget.threeLayers(FREE_CAP));
        assertThat(answeredAfter.lastDoing()).isEqualTo("답하기");
        assertThat(answeredAfter.closeNext()).isFalse();
        assertThat(answeredAfter.wrapped()).as("lastDoing·다음에 닫기만으로는 모른다 — 이력에서 본다").isTrue();
        assertThat(PracticeLoopRouterTest.route(Kind.ANSWER, answeredAfter)).isEqualTo("답하기");
        assertThat(PracticeLoopRouter.closesNext(PracticeLoopRouterTest.code(Kind.ANSWER), answeredAfter)).isTrue();
    }

    @Test
    @DisplayName("정리를 아직 안 한 채 무료 상한에 닿으면 정리(WRAP_UP)로 한 번 닫는다")
    void withoutAnEarlierWrapUpTheFreeLastReplyWrapsUpOnce() throws Exception {
        Before last = PracticeLoopRouter.before(sevenStatuses("할 일: " + PracticeLoopRouter.FIND, "할 일: 답하기"), 7, ReplyBudget.threeLayers(FREE_CAP));
        assertThat(last.wrapped()).isFalse();
        assertThat(PracticeLoopRouterTest.route(Kind.ANSWER, last)).isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouterTest.route(Kind.QUESTION, last)).isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouter.closesNext(PracticeLoopRouterTest.code(Kind.QUESTION), last))
                .as("정리 지시만 붙고 마지막 한마디 지시는 붙지 않는다").isFalse();
    }

    @Test
    @DisplayName("Pro(상한 24)는 같은 정리 이력이어도 지금 그대로다 — 8번째는 평소 표, 24번째는 코치 AI 없이 닫는다")
    void proKeepsTheSameRoutesWithTheSameWrapHistory() throws Exception {
        LoopHistory loop = sevenStatuses("할 일: 정리하기\n단계: 4", "할 일: 답하기\n다음에 닫기: 예");
        Before eighth = PracticeLoopRouter.before(loop, 7);
        assertThat(eighth.freeCapped()).isFalse();
        assertThat(eighth.freeLast()).isFalse();
        assertThat(PracticeLoopRouterTest.route(Kind.ANSWER, eighth)).as("정리 뒤 받아 준 다음 묻지 않은 말은 닫는다").isEqualTo(PracticeLoopRouter.END);
        assertThat(PracticeLoopRouterTest.route(Kind.QUESTION, eighth)).isEqualTo("답하기");
        assertThat(PracticeLoopRouter.closesNext(PracticeLoopRouterTest.code(Kind.QUESTION), eighth)).isTrue();
        Before atLimit = PracticeLoopRouter.before(loop, ReplyBudget.THREE_LAYERS - 1);
        assertThat(atLimit.reply()).isEqualTo(ReplyBudget.THREE_LAYERS);
        assertThat(PracticeLoopRouterTest.route(Kind.QUESTION, atLimit)).isEqualTo(PracticeLoopRouter.END);
        assertThat(PracticeLoopRouter.closesNext(PracticeLoopRouterTest.code(Kind.QUESTION), atLimit)).isFalse();
    }

    @Test
    @DisplayName("연습 루프 라우터: 무료 상한은 24보다 작을 때만 걸리고, 상한 − 1번째에 정리, 상한 번째에 닫는다")
    void theRouterWrapsOneBeforeTheLimitAndClosesAtIt() throws Exception {
        var loop = new LoopHistory(List.of(""), -1);
        assertThat(PracticeLoopRouter.before(loop, 0, ReplyBudget.threeLayers(23)).freeCapped()).isTrue();
        assertThat(PracticeLoopRouter.before(loop, 0, ReplyBudget.threeLayers(24)).freeCapped()).isFalse();
        assertThat(free(FREE_CAP - 1, PracticeLoopRouter.GAP, 3).freeLast()).isFalse();
        assertThat(free(FREE_CAP, PracticeLoopRouter.GAP, 3).freeLast()).isTrue();
        assertThat(pro(24, PracticeLoopRouter.GAP, 3).freeLast()).as("Pro 는 상한에서도 무료 마지막 응답이 아니다").isFalse();

        assertThat(PracticeLoopRouterTest.route(Kind.ANSWER, pro(22, PracticeLoopRouter.GAP, 3))).isEqualTo(PracticeLoopRouter.FIND);
        assertThat(PracticeLoopRouterTest.route(Kind.ANSWER, pro(23, PracticeLoopRouter.GAP, 3))).isEqualTo(PracticeLoopRouter.WRAP_UP);
        assertThat(PracticeLoopRouterTest.route(Kind.ANSWER, pro(24, PracticeLoopRouter.GAP, 3))).isEqualTo(PracticeLoopRouter.END);

        var already = new PracticeLoopRouter.Classified(Kind.CORRECTION, false, "model").withAlready(true);
        assertThat(PracticeLoopRouter.routeAlready(already, pro(22, PracticeLoopRouter.FIND, 4), "답하기", false, false))
                .isEqualTo(PracticeLoopRouter.ASK_DONE);
        assertThat(PracticeLoopRouter.routeAlready(already, pro(23, PracticeLoopRouter.FIND, 4), "답하기", false, false))
                .isEqualTo(PracticeLoopRouter.WRAP_DONE);
        assertThat(PracticeLoopRouter.routeAlready(already, free(FREE_CAP - 2, PracticeLoopRouter.FIND, 4), "답하기", false, false))
                .isEqualTo(PracticeLoopRouter.ASK_DONE);
        assertThat(PracticeLoopRouter.routeAlready(already, free(FREE_CAP - 1, PracticeLoopRouter.FIND, 4), "답하기", false, false))
                .isEqualTo(PracticeLoopRouter.WRAP_DONE);
        assertThat(PracticeLoopRouter.routeAlready(already, free(FREE_CAP, PracticeLoopRouter.FIND, 4), "답하기", false, false))
                .as("무료 상한에서는 대조 쪽 할 일 그대로").isEqualTo("답하기");
    }
}
