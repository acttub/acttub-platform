package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.*;

import java.util.List;
import java.util.Locale;

import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Before;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Kind;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter.Tally;
import org.junit.jupiter.api.Test;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter;

/**
 * SOMA-855: 배우가 "이미 그렇게 했다"고 하면 실험 쪽은 의도를 다시 묻지 않고 한 일을 한 번 묻고, 그다음 다른 행동으로 정리한다.
 * 2026-10-25 02:26 운영(자문 75d33331): 정정 → 내려놓기(의도 다시 묻기) → 정리하기(같은 제안)가 세 번 되풀이됐다.
 */
class PracticeLoopAlreadyTest {

    static Before at(int stage, int reply, String lastDoing, Kind lastKind, boolean closeNext) {
        return new Before(reply, lastDoing, lastKind, new Tally(1, 1, 0), List.of(), false, false, false, closeNext, stage);
    }

    @Test void bothNewTasksHaveFilesInBothLanguages() {
        for (String doing : List.of(PracticeLoopRouter.ASK_DONE, PracticeLoopRouter.WRAP_DONE)) {
            assertThat(DirectVideoPrompts.practiceLoopTask(doing, Locale.KOREAN)).isNotBlank();
            assertThat(DirectVideoPrompts.practiceLoopTask(doing, Locale.ENGLISH)).isNotBlank();
        }
        assertThat(PracticeLoopRouter.stageLine(PracticeLoopRouter.WRAP_DONE, at(4, 9, PracticeLoopRouter.ASK_DONE, Kind.ANSWER, false)))
                .startsWith("4/4");
    }
}
