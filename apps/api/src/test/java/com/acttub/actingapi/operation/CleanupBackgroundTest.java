package com.acttub.actingapi.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.acttub.actingapi.platform.security.AccountSecrets;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 장부에 올린 정리의 첫 시도는 요청이 끝난 뒤에 한다. */
class CleanupBackgroundTest {

    @Test
    @DisplayName("요청은 첫 시도를 맡기기만 하고, 맡길 것이 없으면 아무것도 하지 않는다")
    void requestsOnlyHandOverTheFirstAttempt() {
        AccountCleanup cleanup = mock(AccountCleanup.class);
        List<Runnable> handedOver = new ArrayList<>();
        PostgresObjectCleanupLedger ledger = new PostgresObjectCleanupLedger(mock(EntityManager.class),
                new AccountSecrets("jwt-secret", "hash-key", "encryption-key"), cleanup, handedOver::add);
        List<UUID> operations = List.of(UUID.randomUUID());

        ledger.attempt(List.of());
        ledger.attemptObjectDelete(operations);

        verifyNoInteractions(cleanup);
        assertThat(handedOver).hasSize(1);
        handedOver.getFirst().run();
        verify(cleanup).attempt(operations);
    }

    @Test
    @DisplayName("줄이 다 차도 요청은 실패하지 않고, 줄에 든 것은 서버가 꺼질 때 마저 한다")
    void overflowIsDroppedAndQueuedAttemptsFinishOnShutdown() {
        CleanupBackground background = new CleanupBackground();
        CountDownLatch storageAnswers = new CountDownLatch(1);
        AtomicInteger attempted = new AtomicInteger();
        for (int i = 0; i < CleanupBackground.QUEUE * 2; i++) {
            background.execute(() -> {
                await(storageAnswers);
                attempted.incrementAndGet();
            });
        }
        assertThat(attempted).hasValue(0);

        storageAnswers.countDown();
        background.shutdown();
        assertThat(attempted.get()).isBetween(CleanupBackground.QUEUE, CleanupBackground.QUEUE + 10);

        int before = attempted.get();
        background.execute(attempted::incrementAndGet);
        assertThat(attempted).hasValue(before);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
