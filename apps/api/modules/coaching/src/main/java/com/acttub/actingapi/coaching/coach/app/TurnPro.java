package com.acttub.actingapi.coaching.coach.app;

import java.util.UUID;

/**
 * 한 턴이 쓰는 Pro 판정. 처음 물을 때 한 번만 읽어, 한 턴 안에서 모델·관찰·기억이 다른 판정을 쓰지 않는다. 읽지 못했으면 Pro 도
 * 무료도 아니다 — Pro 에게만 주는 것은 주지 않고, 무료라서 빼는 것도 빼지 않는다.
 */
final class TurnPro {
    private enum Answer { PRO, FREE, UNKNOWN }

    private final CoachPro source;
    private final UUID userId;
    private Answer answer;

    TurnPro(CoachPro source, UUID userId) {
        this.source = source;
        this.userId = userId;
    }

    boolean pro() {
        return answer() == Answer.PRO;
    }

    boolean free() {
        return answer() == Answer.FREE;
    }

    private Answer answer() {
        if (answer == null) {
            try {
                answer = userId == null ? Answer.UNKNOWN : source.pro(userId) ? Answer.PRO : Answer.FREE;
            } catch (RuntimeException failure) {
                answer = Answer.UNKNOWN;
            }
        }
        return answer;
    }
}
