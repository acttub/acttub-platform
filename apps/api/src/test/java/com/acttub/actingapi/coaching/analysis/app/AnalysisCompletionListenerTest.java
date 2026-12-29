package com.acttub.actingapi.coaching.analysis.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 분석 완료를 여럿에게 알린다(SOMA-780: 알림과 첫 질문 미리 쓰기). */
class AnalysisCompletionListenerTest {
    final UUID session = UUID.randomUUID();
    final UUID owner = UUID.randomUUID();

    @Test void everyListenerHearsEvenWhenOthersFailAndTheFailuresComeBackTogether() {
        var heard = new ArrayList<String>();
        AnalysisCompletionListener push = (id, user) -> heard.add("push " + id);
        AnalysisCompletionListener broken = (id, user) -> { throw new IllegalStateException("push down"); };
        AnalysisCompletionListener alsoBroken = (id, user) -> { throw new IllegalStateException("second"); };
        AnalysisCompletionListener coach = (id, user) -> heard.add("coach " + id + " " + user);
        var all = AnalysisCompletionListener.all(List.of(push, broken, coach, alsoBroken));

        assertThatThrownBy(() -> all.onAnalysisComplete(session, owner)).hasMessage("push down")
                .satisfies(failure -> assertThat(failure.getSuppressed()).hasSize(1));
        assertThat(heard).containsExactly("push " + session, "coach " + session + " " + owner);
    }

    @Test void noneOrOneListenerNeedsNoWrapper() {
        assertThat(AnalysisCompletionListener.all(null)).isNull();
        assertThat(AnalysisCompletionListener.all(List.of())).isNull();
        AnalysisCompletionListener only = (id, user) -> { };
        assertThat(AnalysisCompletionListener.all(List.of(only))).isSameAs(only);
    }
}
