package com.acttub.actingapi.integration.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.Test;

class FfmpegLockTest {

    @Test
    void aWaiterGivesUpAtItsLimitAndTheNextOneRunsAfterRelease() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> {
            try {
                FfmpegLock.run(Duration.ofSeconds(10), () -> {
                    held.countDown();
                    release.await();
                    return null;
                });
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        });
        held.await();
        try {
            assertThatThrownBy(() -> FfmpegLock.run(Duration.ofMillis(50), () -> "ran")).isInstanceOf(FfmpegLock.Busy.class);
        } finally {
            release.countDown();
        }
        holder.join();
        assertThat(FfmpegLock.run(Duration.ofSeconds(10), () -> "ran")).isEqualTo("ran");
    }

    @Test
    void aRequestStopsWaitingBeforeTheAppGivesUp() {
        assertThat(FfmpegLock.REQUEST_WAIT).isLessThan(Duration.ofSeconds(120));
    }
}
