package com.acttub.actingapi.reading.reading.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/** 한꺼번에 도는 일의 자리 — 고품질 목소리(cloud-voice.md 「규칙·제약」)와 대본 나누기(script.md 「나누기 작업」)가 함께 쓴다. */
class AccountSlotsTest {
    private static final UUID ONE = UUID.randomUUID();
    private final AccountSlots slots = new AccountSlots(20, 5);

    @Test
    void onePersonHoldsNoMoreThanTheirShare() {
        assertThat(slots.enter(ONE, 4, Duration.ZERO)).isEqualTo(1);
        assertThat(slots.enter(ONE, 1, Duration.ZERO)).isEqualTo(2);
        assertThat(slots.enter(ONE, 1, Duration.ZERO)).as("자리가 없다").isZero();
        assertThat(slots.enter(UUID.randomUUID(), 5, Duration.ZERO)).as("다른 사람은 막지 않는다").isEqualTo(1);
        slots.leave(ONE, 1);
        assertThat(slots.enter(ONE, 1, Duration.ZERO)).isEqualTo(2);
    }

    @Test
    void theServerHoldsNoMoreThanItsShare() {
        for (int i = 0; i < 4; i++) {
            assertThat(slots.enter(UUID.randomUUID(), 5, Duration.ZERO)).isEqualTo(1);
        }
        assertThat(slots.enter(ONE, 1, Duration.ZERO)).isZero();
    }

    @Test
    void aWaitingTaskGetsInWhenAnotherLeaves() throws Exception {
        slots.enter(ONE, 5, Duration.ZERO);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var waiting = pool.submit(() -> slots.enter(ONE, 1, Duration.ofSeconds(30)));
            Thread.sleep(50);
            assertThat(waiting.isDone()).isFalse();
            slots.leave(ONE, 5);
            assertThat(waiting.get(10, TimeUnit.SECONDS)).isEqualTo(1);
        }
    }
}
