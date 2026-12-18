package com.acttub.actingapi.coaching.memory.adapter.sched;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.acttub.actingapi.coaching.memory.app.ActorMemoryUpdateWorker;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

class MemoryWorkerSchedulerTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(MemoryWorkerScheduler.class)
            .withBean(RecordingFailureReporter.class, RecordingFailureReporter::new);

    /**
     * 분석 워커와 스위치를 공유한다 — "이 프로세스가 뒤에서 도는 일의 주인인가"가 하나의 질문이다. 스위치를 나누면
     * 한쪽만 켠 프로세스가 생겨 두 소비자가 같은 잡을 나눠 집는다.
     */
    @Test
    @DisplayName("꺼진 스위치는 기억 갱신 풀을 만들지 않는다")
    void disabledSwitchNeverCreatesBackgroundPool() {
        runner.withPropertyValues("ANALYSIS_WORKER_ENABLED=false")
                .run(context -> assertThat(context)
                        .doesNotHaveBean("memoryWorkerExecutor"));
    }

    @Test
    @DisplayName("기억 갱신은 데몬 한 칸으로만 돈다")
    void enabledPoolRunsOnASingleDaemonSlot() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            ThreadPoolTaskExecutor executor = context.getBean(
                    "memoryWorkerExecutor", ThreadPoolTaskExecutor.class);
            assertThat(executor.getCorePoolSize()).isEqualTo(1);
            assertThat(executor.getMaxPoolSize()).isEqualTo(1);
            assertThat(executor.getThreadNamePrefix()).isEqualTo("memory-worker-");
            assertThat(executor.isDaemon()).isTrue();
        });
    }

    @Test
    void cycleFailureIsReported() {
        ActorMemoryUpdateWorker worker = mock(ActorMemoryUpdateWorker.class);
        RuntimeException failure = new IllegalStateException("cycle failed");
        when(worker.runOnce()).thenThrow(failure);
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
        when(executor.getActiveCount()).thenReturn(0);
        doAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return null;
        }).when(executor).execute(any(Runnable.class));

        scheduler(worker, executor, reporter).poll();

        assertThat(reporter.reports()).singleElement().satisfies(report -> {
            assertThat(report.failure()).isSameAs(failure);
            assertThat(report.context()).isEqualTo("MemoryWorkerScheduler.cycle");
        });
    }

    @Test
    void rejectedDrainTaskIsNotReported() {
        ActorMemoryUpdateWorker worker = mock(ActorMemoryUpdateWorker.class);
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
        when(executor.getActiveCount()).thenReturn(0);
        doThrow(new TaskRejectedException("full"))
                .when(executor).execute(any(Runnable.class));

        scheduler(worker, executor, reporter).poll();

        assertThat(reporter.reports()).isEmpty();
    }

    /** 끌 때(배포) 기한 안에 끝나는 갱신은 기다리고, 그 뒤로 새 작업을 집지 않는다(SOMA-1332). */
    @Test
    void closingWaitsForAJobThatFinishesInTimeAndTakesNoOther() throws Exception {
        ActorMemoryUpdateWorker worker = mock(ActorMemoryUpdateWorker.class);
        CountDownLatch started = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        AtomicBoolean finished = new AtomicBoolean();
        AtomicBoolean interrupted = new AtomicBoolean();
        when(worker.runOnce()).thenAnswer(call -> {
            calls.incrementAndGet();
            started.countDown();
            try {
                Thread.sleep(300);
                finished.set(true);
            } catch (InterruptedException e) {
                interrupted.set(true);
            }
            return true;
        });
        runner.withBean(ActorMemoryUpdateWorker.class, () -> worker)
                .withPropertyValues("ANALYSIS_WORKER_DRAIN_SEC=10")
                .run(context -> {
                    context.getBean(MemoryWorkerScheduler.class).poll();
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                });
        assertThat(finished).as("문맥을 닫는 동안 기다렸다").isTrue();
        assertThat(interrupted).isFalse();
        assertThat(calls).hasValue(1);
    }

    /** 기한을 넘기는 갱신은 인터럽트한다 — 워커가 그 작업을 대기로 돌린다. 문맥 닫기는 그 반납까지 기다린다. */
    @Test
    void closingInterruptsAJobThatOutlivesTheDrain() throws Exception {
        ActorMemoryUpdateWorker worker = mock(ActorMemoryUpdateWorker.class);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        when(worker.runOnce()).thenAnswer(call -> {
            started.countDown();
            try {
                new CountDownLatch(1).await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                interrupted.countDown();
            }
            return true;
        });
        runner.withBean(ActorMemoryUpdateWorker.class, () -> worker)
                .withPropertyValues("ANALYSIS_WORKER_DRAIN_SEC=0.1")
                .run(context -> {
                    context.getBean(MemoryWorkerScheduler.class).poll();
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                });
        assertThat(interrupted.getCount()).isZero();
    }

    /**
     * 기다림은 문맥이 닫히기 시작할 때부터 센다 — 앞서 닫히는 다른 빈(다른 워커·HTTP 마무리)이 기한을 다 쓰면 이 빈을 닫을 때
     * 더 기다리지 않고 곧바로 끊는다. 빈을 닫을 때부터 세면 워커마다 기다림이 쌓여 stop_grace_period(40초)를 넘는다(SOMA-1332).
     */
    @Test
    void theDrainCountsFromWhenTheContextStartsClosing() throws Exception {
        ActorMemoryUpdateWorker worker = mock(ActorMemoryUpdateWorker.class);
        CountDownLatch started = new CountDownLatch(1);
        AtomicLong interruptedAt = new AtomicLong();
        when(worker.runOnce()).thenAnswer(call -> {
            started.countDown();
            try {
                new CountDownLatch(1).await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                interruptedAt.set(System.nanoTime());
            }
            return true;
        });
        AtomicLong closingAt = new AtomicLong();
        runner.withBean(ActorMemoryUpdateWorker.class, () -> worker)
                .withPropertyValues("ANALYSIS_WORKER_DRAIN_SEC=1")
                .run(context -> {
                    context.getBean(MemoryWorkerScheduler.class).poll();
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                    closingAt.set(System.nanoTime());
                    context.publishEvent(new ContextClosedEvent(context.getSourceApplicationContext()));
                    Thread.sleep(1_500);
                    // 빈을 닫기 전(HTTP 마무리가 길어진 경우)에도 기한에 끊는다.
                    assertThat(interruptedAt.get()).isPositive();
                });
        assertThat(interruptedAt.get()).isPositive();
        assertThat(Duration.ofNanos(interruptedAt.get() - closingAt.get())).isLessThan(Duration.ofMillis(2_000));
    }

    @SuppressWarnings("unchecked")
    private static MemoryWorkerScheduler scheduler(
            ActorMemoryUpdateWorker worker,
            ThreadPoolTaskExecutor executor,
            RecordingFailureReporter reporter) {
        ObjectProvider<ActorMemoryUpdateWorker> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(worker);
        return new MemoryWorkerScheduler(provider, executor, reporter, 20);
    }
}
