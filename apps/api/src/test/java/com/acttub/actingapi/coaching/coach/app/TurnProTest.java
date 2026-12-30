package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class TurnProTest {
    @Test
    void theAnswerIsReadOnceAndStaysTheSameForTheTurn() {
        var asked = new AtomicInteger();
        // 두 번째부터는 구독이 바뀐 것처럼 답한다.
        var turn = new TurnPro(user -> asked.getAndIncrement() == 0, UUID.randomUUID());

        assertThat(turn.pro()).isTrue();
        assertThat(turn.free()).isFalse();
        assertThat(turn.pro()).isTrue();
        assertThat(asked).hasValue(1);
    }

    @Test
    void aFailedReadIsNeitherProNorFree() {
        var asked = new AtomicInteger();
        var turn = new TurnPro(user -> {
            asked.incrementAndGet();
            throw new IllegalStateException("billing down");
        }, UUID.randomUUID());

        assertThat(turn.pro()).isFalse();
        assertThat(turn.free()).isFalse();
        assertThat(asked).hasValue(1);
        assertThat(new TurnPro(user -> true, null).pro()).isFalse();
    }
}
