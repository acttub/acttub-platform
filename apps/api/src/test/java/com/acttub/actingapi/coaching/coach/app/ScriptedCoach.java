package com.acttub.actingapi.coaching.coach.app;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.domain.CoachReplyText;
import tools.jackson.databind.node.ObjectNode;

/**
 * 시험용 코치. 미리 넣은 답을 차례로 내고, 답마다 코치가 받은 배우 칸(프로필·지난 맥락)을 남긴다. 모델은 부르지 않는다.
 *
 * <p>대화의 저장·재전송·충돌을 HTTP 로 보는 시험이 쓴다. 코치의 말과 상태는 운영 코치({@link DirectVideoCoach})와 같은 길로
 * 만든다 — 답의 숨은 칸(설계·상태)은 떼어 대화 상태에 두고 본문만 배우에게 보인다.
 */
public final class ScriptedCoach implements Coach {
    private record Line(String raw, String endReason) {
    }

    private final Deque<Line> lines = new ArrayDeque<>();
    private final List<String> actorBlocks = new ArrayList<>();
    /** 답을 쓰는 사이에 일어나는 일(탈퇴, 다른 기기의 답)을 세우는 자리다. */
    private volatile Runnable duringTurn;

    /** 다음 답. 숨은 칸을 함께 적을 수 있다. */
    public synchronized void says(String raw) {
        lines.addLast(new Line(raw, null));
    }

    /** 대화를 닫는 다음 답. {@code endReason} 은 코치의 종료 사유(actor_finished, turn_budget, interrupted 등)다. */
    public synchronized void closes(String raw, String endReason) {
        lines.addLast(new Line(raw, endReason));
    }

    /** 다음 답을 내기 직전에 한 번 돈다. */
    public void duringNextTurn(Runnable hook) {
        duringTurn = hook;
    }

    public synchronized int turns() {
        return actorBlocks.size();
    }

    /** 마지막 답에 넘어온 배우 칸. 운영 코치의 지시문 맨 앞과 같다. */
    public synchronized String lastActorBlock() {
        return actorBlocks.getLast();
    }

    public synchronized void reset() {
        lines.clear();
        actorBlocks.clear();
        duringTurn = null;
    }

    @Override
    public CoachResult turn(CoachSessionSnapshot session, String actorText, UUID operationId, CoachStream stream) {
        Line line;
        synchronized (this) {
            actorBlocks.add(CoachPrompt.actorProfileBlock(session.actorProfile())
                    + CoachPrompt.priorContextBlock(session.priorForModel().withoutCoachGuesses()));
            line = lines.pollFirst();
        }
        Runnable hook = duringTurn;
        duringTurn = null;
        if (hook != null) {
            hook.run();
        }
        if (line == null) {
            throw new IllegalStateException("external model unavailable");
        }
        ObjectNode state = DirectVideoCoach.nextState(session);
        CoachReplyText.Parsed parsed = CoachReplyText.parse(line.raw());
        DirectVideoPracticeLoop.remember(state, parsed);
        return CoachTurns.result(session, actorText, parsed.message(), state, line.endReason());
    }
}
