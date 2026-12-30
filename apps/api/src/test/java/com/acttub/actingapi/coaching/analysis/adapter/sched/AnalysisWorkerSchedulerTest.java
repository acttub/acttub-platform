package com.acttub.actingapi.coaching.analysis.adapter.sched;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import com.acttub.actingapi.coaching.analysis.app.AnalysisWorker;
import com.acttub.actingapi.coaching.practice.app.PracticeVideoPurge;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

class AnalysisWorkerSchedulerTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(AnalysisWorkerScheduler.class)
            .withBean(RecordingFailureReporter.class, RecordingFailureReporter::new);

    @Test
    void disabledSwitchNeverCreatesBackgroundPool() {
        runner.withPropertyValues("ANALYSIS_WORKER_ENABLED=false")
                .run(context -> assertThat(context)
                        .doesNotHaveBean("analysisWorkerExecutor"));
    }

    @Test
    void enabledPoolUsesConfiguredDaemonConcurrency() {
        runner.withPropertyValues("ANALYSIS_WORKER_CONCURRENCY=3")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    ThreadPoolTaskExecutor executor = context.getBean(
                            "analysisWorkerExecutor", ThreadPoolTaskExecutor.class);
                    assertThat(executor.getCorePoolSize()).isEqualTo(3);
                    assertThat(executor.getMaxPoolSize()).isEqualTo(3);
                    assertThat(executor.getThreadNamePrefix()).isEqualTo("analysis-worker-");
                    assertThat(executor.isDaemon()).isTrue();
                });
    }

    @Test
    void cycleAndSweepFailuresAreReported() {
        AnalysisWorker worker = mock(AnalysisWorker.class);
        RuntimeException cycleFailure = new IllegalStateException("cycle failed");
        RuntimeException sweepFailure = new IllegalStateException("sweep failed");
        when(worker.runOnce()).thenThrow(cycleFailure);
        when(worker.sweep()).thenThrow(sweepFailure);

        RecordingFailureReporter reporter = new RecordingFailureReporter();
        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
        when(executor.getMaxPoolSize()).thenReturn(1);
        when(executor.getActiveCount()).thenReturn(0);
        doAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return null;
        }).when(executor).execute(any(Runnable.class));

        AnalysisWorkerScheduler scheduler = scheduler(worker, executor, reporter);
        scheduler.poll();
        scheduler.sweep();

        assertThat(reporter.reports())
                .extracting(RecordingFailureReporter.Report::failure)
                .containsExactly(cycleFailure, sweepFailure);
        assertThat(reporter.reports())
                .extracting(RecordingFailureReporter.Report::context)
                .containsExactly(
                        "AnalysisWorkerScheduler.cycle",
                        "AnalysisWorkerScheduler.sweep");
    }

    @Test
    void aRejectedDrainTaskIsNotReported() {
        AnalysisWorker worker = mock(AnalysisWorker.class);
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
        when(executor.getMaxPoolSize()).thenReturn(1);
        when(executor.getActiveCount()).thenReturn(0);
        doThrow(new TaskRejectedException("full"))
                .when(executor).execute(any(Runnable.class));

        scheduler(worker, executor, reporter).poll();

        assertThat(reporter.reports()).isEmpty();
    }

    /** 새 작업은 다음 주기를 기다리지 않는다. 워커가 마지막 확인을 끝내는 사이에 들어와도 놓치지 않는다. */
    @Test
    void anAddedJobIsTakenAtOnceEvenWhenTheWorkerWasAboutToStop() throws Exception {
        AnalysisWorker worker = mock(AnalysisWorker.class);
        CountDownLatch looking = new CountDownLatch(1);
        CountDownLatch addedMeanwhile = new CountDownLatch(1);
        CountDownLatch lookedAgain = new CountDownLatch(2);
        when(worker.runOnce()).thenAnswer(call -> {
            looking.countDown();
            addedMeanwhile.await(5, TimeUnit.SECONDS);
            lookedAgain.countDown();
            return false;
        });
        runner.withBean(AnalysisWorker.class, () -> worker)
                .withPropertyValues("ANALYSIS_WORKER_POLL_INTERVAL_SEC=3600")
                .run(context -> {
                    AnalysisWorkerScheduler scheduler = context.getBean(AnalysisWorkerScheduler.class);
                    scheduler.added();
                    assertThat(looking.await(5, TimeUnit.SECONDS)).isTrue();
                    // 자리가 하나뿐이라 새로 시작하지 못한다. 그래도 도는 워커가 한 번 더 본다.
                    scheduler.added();
                    addedMeanwhile.countDown();
                    assertThat(lookedAgain.await(5, TimeUnit.SECONDS)).isTrue();
                });
    }

    /** 끌 때(배포) 기한 안에 끝나는 분석은 기다리고, 그 뒤로 새 작업을 집지 않는다(SOMA-1332). */
    @Test
    void closingWaitsForAJobThatFinishesInTimeAndTakesNoOther() throws Exception {
        AnalysisWorker worker = mock(AnalysisWorker.class);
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
        runner.withBean(AnalysisWorker.class, () -> worker)
                .withPropertyValues("ANALYSIS_WORKER_DRAIN_SEC=10")
                .run(context -> {
                    context.getBean(AnalysisWorkerScheduler.class).poll();
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                });
        assertThat(finished).as("문맥을 닫는 동안 기다렸다").isTrue();
        assertThat(interrupted).isFalse();
        assertThat(calls).hasValue(1);
    }

    /** 기한을 넘기는 분석은 인터럽트한다 — 워커가 그 작업을 대기로 돌린다. 문맥 닫기는 그 반납까지 기다린다. */
    @Test
    void closingInterruptsAJobThatOutlivesTheDrain() throws Exception {
        AnalysisWorker worker = mock(AnalysisWorker.class);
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
        runner.withBean(AnalysisWorker.class, () -> worker)
                .withPropertyValues("ANALYSIS_WORKER_DRAIN_SEC=0.1")
                .run(context -> {
                    context.getBean(AnalysisWorkerScheduler.class).poll();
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
        AnalysisWorker worker = mock(AnalysisWorker.class);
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
        runner.withBean(AnalysisWorker.class, () -> worker)
                .withPropertyValues("ANALYSIS_WORKER_DRAIN_SEC=1")
                .run(context -> {
                    context.getBean(AnalysisWorkerScheduler.class).poll();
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

    @Test
    void aFailedSweepStillPurgesTheVideosThatAreDue() {
        AnalysisWorker worker = mock(AnalysisWorker.class);
        when(worker.sweep()).thenThrow(new IllegalStateException("sweep failed"));
        PracticeVideoPurge purge = mock(PracticeVideoPurge.class);
        RuntimeException purgeFailure = new IllegalStateException("purge failed");
        doThrow(purgeFailure).when(purge).run();
        RecordingFailureReporter reporter = new RecordingFailureReporter();

        scheduler(worker, purge, mock(ThreadPoolTaskExecutor.class), reporter).sweep();

        verify(purge).run();
        assertThat(reporter.reports()).extracting(RecordingFailureReporter.Report::failure).contains(purgeFailure).hasSize(2);
    }

    private static AnalysisWorkerScheduler scheduler(
            AnalysisWorker worker, ThreadPoolTaskExecutor executor, RecordingFailureReporter reporter) {
        return scheduler(worker, mock(PracticeVideoPurge.class), executor, reporter);
    }

    @SuppressWarnings("unchecked")
    private static AnalysisWorkerScheduler scheduler(
            AnalysisWorker worker,
            PracticeVideoPurge purge,
            ThreadPoolTaskExecutor executor,
            RecordingFailureReporter reporter) {
        ObjectProvider<AnalysisWorker> provider = mock(ObjectProvider.class);
        // 원장마다 워커 하나다(옛 external_operations·0.1.0 ai_jobs) — 스케줄러는 있는 것을 모두 돌린다.
        when(provider.orderedStream())
                .thenAnswer(invocation -> worker == null ? java.util.stream.Stream.empty() : java.util.stream.Stream.of(worker));
        ObjectProvider<PracticeVideoPurge> purges = mock(ObjectProvider.class);
        doAnswer(invocation -> {
            invocation.getArgument(0, Consumer.class).accept(purge);
            return null;
        }).when(purges).ifAvailable(any());
        return new AnalysisWorkerScheduler(provider, purges, executor, reporter, 20);
    }
}
