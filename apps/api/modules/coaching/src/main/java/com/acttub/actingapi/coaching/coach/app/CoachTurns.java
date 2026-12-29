package com.acttub.actingapi.coaching.coach.app;

import java.util.ArrayList;
import java.util.List;

import com.acttub.actingapi.coaching.coach.domain.CoachTurnSnapshot;
import com.acttub.actingapi.platform.json.LenientJson;
import tools.jackson.databind.node.ObjectNode;

/** 코치 답 하나를 대화에 붙이는 일: 턴 두 개를 더하고, 닫히는 답이면 종료 사유를 적는다. */
final class CoachTurns {
    private CoachTurns() {
    }

    static CoachResult result(CoachSessionSnapshot session, String actorText, String message,
            ObjectNode state, String endReason) {
        // 저장 턴과 응답이 같은 평문을 쓰도록 여기 한 곳에서 Markdown 기호를 걷는다 (CONTRACT.md §8-5).
        message = PlainCoachText.plain(message);
        if (message.isEmpty()) throw new IllegalStateException("empty coaching reply after removing markup");
        List<CoachTurnSnapshot> turns = new ArrayList<>(session.turns());
        if (actorText != null) { turns.add(new CoachTurnSnapshot("actor", actorText)); }
        turns.add(new CoachTurnSnapshot("ai", message));
        CoachSessionSnapshot next = session.withTurns(turns).withCoachingState(session.experienceVersion(),
                LenientJson.asLong(state.path("revision")), state, endReason == null ? "open" : "closed",
                endReason == null ? "" : endReason);
        return new CoachResult(next, new CoachReply(message, endReason == null ? "continue" : "complete"));
    }

    static String turnId(CoachSessionSnapshot session, int index) {
        return "turn:" + session.sessionId() + ":" + index;
    }
}
