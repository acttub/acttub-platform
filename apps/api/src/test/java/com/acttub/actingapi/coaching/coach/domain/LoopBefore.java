package com.acttub.actingapi.coaching.coach.domain;

import java.util.List;

import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Before;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Kind;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Tally;

/** 시험용 {@link Before} 조립. 시험이 보지 않는 뒤쪽 칸을 채운다. */
public final class LoopBefore {
    private LoopBefore() { }

    /** 정리 이력은 직전 할 일과 다음에 닫기 표시로 짐작한다(정리 뒤에만 다음에 닫기가 붙는다). */
    public static Before of(int reply, String lastDoing, Kind lastKind, Tally tally, List<String> avoid, boolean habitDropped,
            boolean choiceExplained, boolean keep, boolean closeNext, int stage, ReplyBudget budget) {
        return new Before(reply, lastDoing, lastKind, tally, avoid, habitDropped, choiceExplained, keep, closeNext, stage, budget,
                closeNext || (lastDoing != null && lastDoing.startsWith(PracticeLoopRouter.WRAP_UP)));
    }

    public static Before of(int reply, String lastDoing, Kind lastKind, Tally tally, List<String> avoid, boolean habitDropped,
            boolean choiceExplained, boolean keep, boolean closeNext, int stage) {
        return of(reply, lastDoing, lastKind, tally, avoid, habitDropped, choiceExplained, keep, closeNext, stage,
                ReplyBudget.threeLayers(0));
    }

    public static Before of(int reply, String lastDoing, Kind lastKind, Tally tally, List<String> avoid, boolean habitDropped,
            boolean choiceExplained, boolean keep, boolean closeNext) {
        return of(reply, lastDoing, lastKind, tally, avoid, habitDropped, choiceExplained, keep, closeNext, 1);
    }
}
