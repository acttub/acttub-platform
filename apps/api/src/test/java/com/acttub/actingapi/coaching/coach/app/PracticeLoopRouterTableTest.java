package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Before;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Kind;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Tally;
import com.acttub.actingapi.integration.llm.StructuredJson;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter;

/** 연습 루프의 할 일 표: 분류 읽기, 상태 칸에서 흐름 다시 세기, 할 일 고르기, 다음 상태 칸 쓰기. */
class PracticeLoopRouterTableTest {

    @Test void classificationOutputMustBeTheKnownSignalList() {
        assertThatThrownBy(() -> DirectVideoPracticeLoop.classified("[]")).hasMessage("JSON output must be an object");
        assertThatThrownBy(() -> DirectVideoPracticeLoop.classified("{\"signals\":\"answered\"}")).hasMessage("invalid practice loop classification");
        assertThatThrownBy(() -> DirectVideoPracticeLoop.classified("{\"signals\":[1]}")).hasMessage("unknown practice loop classification");
        assertThatThrownBy(() -> DirectVideoPracticeLoop.classified("{\"signals\":[]}")).hasMessage("empty practice loop classification");
        assertThatThrownBy(() -> PracticeLoopRouter.classify(List.of("want", "ack"))).hasMessage("empty practice loop classification");
    }

    ObjectNode loop(String... statuses) {
        ObjectNode loop = StructuredJson.MAPPER.createObjectNode();
        var array = loop.putArray("statuses");
        for (String status : statuses) array.add(status);
        return loop;
    }

    @Test void theFlowIsRecountedFromStoredStatusLines() {
        JsonNode loop = loop("할 일: 비추기\n배우의 말: 답", "할 일: 방법 주기\n배우의 말: 선택 설명\n지키기: 예\n피할 것: 웃음, 시선 / 손 · 고개");
        Before b = PracticeLoopRouter.before(DirectVideoPracticeLoop.history(loop), 2);
        assertThat(b.reply()).isEqualTo(3);
        assertThat(b.lastDoing()).isEqualTo("방법 주기");
        assertThat(b.lastKind()).isEqualTo(Kind.CHOICE);
        assertThat(b.tally()).isEqualTo(new Tally(1, 0, 1));
        assertThat(b.choiceExplained()).isTrue();
        assertThat(b.keep()).isTrue();
        assertThat(b.avoid()).containsExactly("웃음", "시선", "손", "고개");
        assertThat(b.stage()).isEqualTo(2);

        Before none = PracticeLoopRouter.before(DirectVideoPracticeLoop.history(null), 2);
        assertThat(none.lastDoing()).isEqualTo("비추기");
        assertThat(PracticeLoopRouter.before(DirectVideoPracticeLoop.history(StructuredJson.MAPPER.createObjectNode().put("statuses", "x")), 1).lastDoing()).isEqualTo("비추기");
        assertThat(PracticeLoopRouter.stayed(DirectVideoPracticeLoop.history(null), 3)).isZero();
        assertThat(PracticeLoopRouter.answers(DirectVideoPracticeLoop.history(null), 2)).isEmpty();
        assertThat(PracticeLoopRouter.latestWant(DirectVideoPracticeLoop.history(null), 2)).isEmpty();
        assertThat(PracticeLoopRouter.lineFixed(DirectVideoPracticeLoop.history(null), 2)).isFalse();
        assertThat(PracticeLoopRouter.latestWant(DirectVideoPracticeLoop.history(StructuredJson.MAPPER.createObjectNode().put("statuses", "x")), 1)).isEmpty();
        assertThat(PracticeLoopRouter.lineFixed(DirectVideoPracticeLoop.history(StructuredJson.MAPPER.createObjectNode().put("statuses", "x")), 1)).isFalse();
        assertThat(PracticeLoopRouter.answers(DirectVideoPracticeLoop.history(StructuredJson.MAPPER.createObjectNode().put("statuses", "x")), 1)).isEmpty();
    }

    @Test void afterAResumeTheFirstActorLineIsTreatedLikeTheLineAfterAWrapNotAnImmediateEnd() {
        var loop = StructuredJson.MAPPER.createObjectNode();
        loop.putArray("statuses").add("비추기").add("끝");
        assertThat(PracticeLoopRouter.before(DirectVideoPracticeLoop.history(loop), 2).lastDoing()).isEqualTo("끝");
        loop.put(PracticeLoopRouter.RESUMED_AT, 2);
        assertThat(PracticeLoopRouter.before(DirectVideoPracticeLoop.history(loop), 2).lastDoing()).isEqualTo(PracticeLoopRouter.WRAP_UP);
        // 이어 간 응답이 하나 더 쌓이면 표시는 더 이상 먹지 않는다.
        loop.withArray("statuses").add("끝");
        assertThat(PracticeLoopRouter.before(DirectVideoPracticeLoop.history(loop), 3).lastDoing()).isEqualTo("끝");
    }
}
