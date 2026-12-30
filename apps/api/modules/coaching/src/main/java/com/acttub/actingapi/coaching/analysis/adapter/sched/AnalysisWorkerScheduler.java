package com.acttub.actingapi.coaching.analysis.adapter.sched;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.acttub.actingapi.coaching.analysis.app.AnalysisWorker;
import com.acttub.actingapi.coaching.practice.app.AnalysisQueue;
import com.acttub.actingapi.coaching.practice.app.PracticeVideoPurge;
import com.acttub.actingapi.platform.observability.DrainOnClose;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.ScheduledTaskLog;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Spring 스케줄러가 유휴 폴을 시작하고, 실제 일감은 제한된 데몬 풀에서 비운다.
 *
 * <p>끌 때(배포)는 {@link DrainOnClose} 로 새 작업을 집지 않고 하던 분석을 {@code ANALYSIS_WORKER_DRAIN_SEC} 까지 기다린 뒤
 * 인터럽트한다. 끊긴 작업은 워커가 대기로 돌려 다음 서버가 lease(30분)를 기다리지 않고 이어 받는다(SOMA-1332).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        name = "ANALYSIS_WORKER_ENABLED",
        havingValue = "true",
        matchIfMissing = true)
class AnalysisWorkerScheduler implements AnalysisQueue {
    private static final Logger LOGGER =
            Logger.getLogger(AnalysisWorkerScheduler.class.getName());

    /**
      * 지금은 0.1.0 의 {@code ai_jobs} 를 집는 워커 하나다 (practice.analyze). 옛 {@code external_operations} 를 집던
      * 워커는 SOMA-1140 에서 지웠다.
      */
    private final java.util.List<AnalysisWorker> workers;
    private final ObjectProvider<PracticeVideoPurge> videoPurge;
    private final ThreadPoolTaskExecutor executor;
    private final FailureReporter failureReporter;
    private final DrainOnClose drain;
    private final AtomicBoolean added = new AtomicBoolean();

    AnalysisWorkerScheduler(
            ObjectProvider<AnalysisWorker> worker,
            ObjectProvider<PracticeVideoPurge> videoPurge,
            @Qualifier("analysisWorkerExecutor") ThreadPoolTaskExecutor executor,
            FailureReporter failureReporter,
            // compose stop_grace_period(40초) 안에서 HTTP 마무리와 겹쳐 기다리고 반납할 시간을 남긴다.
            @org.springframework.beans.factory.annotation.Value(
                    "${ANALYSIS_WORKER_DRAIN_SEC:20}") double drainSeconds) {
        this.workers = worker.orderedStream().toList();
        this.videoPurge = videoPurge;
        this.executor = executor;
        this.failureReporter = failureReporter;
        this.drain = new DrainOnClose(
                executor::getThreadPoolExecutor, Duration.ofMillis(positiveMillis(drainSeconds)), "analysis-worker-cutoff");
    }

    @Bean("analysisWorkerExecutor")
    static ThreadPoolTaskExecutor analysisWorkerExecutor(
            @org.springframework.beans.factory.annotation.Value(
                    "${ANALYSIS_WORKER_CONCURRENCY:1}") int concurrency) {
        if (concurrency <= 0) {
            throw new IllegalStateException("analysis worker settings must be positive");
        }
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(concurrency);
        executor.setMaxPoolSize(concurrency);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("analysis-worker-");
        executor.setDaemon(true);
        // Spring 이 끌 때 풀을 건드리지 않게 한다. 기다림(awaitTermination)은 없다 — 기다리고 끊는 것은 shutdown() 이 한다.
        executor.setWaitForTasksToCompleteOnShutdown(true);
        return executor;
    }

    @Bean("analysisWorkerPollIntervalMillis")
    static Long analysisWorkerPollIntervalMillis(
            @org.springframework.beans.factory.annotation.Value(
                    "${ANALYSIS_WORKER_POLL_INTERVAL_SEC:2.0}") double seconds) {
        return positiveMillis(seconds);
    }

    @Bean("analysisSweepIntervalMillis")
    static Long analysisSweepIntervalMillis(
            @org.springframework.beans.factory.annotation.Value(
                    "${ANALYSIS_SWEEP_INTERVAL_SEC:60.0}") double seconds) {
        return positiveMillis(seconds);
    }

    /** 작업이 들어왔다. 워커가 큐를 비우는 끝에 걸렸어도 놓치지 않게 표시를 먼저 남긴다. */
    @Override
    public void added() {
        added.set(true);
        poll();
    }

    @Scheduled(
            fixedDelayString = "#{@analysisWorkerPollIntervalMillis}",
            initialDelayString = "0")
    void poll() {
        if (drain.stopping() || workers.isEmpty()) {
            return;
        }
        int openSlots = executor.getMaxPoolSize() - executor.getActiveCount();
        for (int index = 0; index < openSlots; index++) {
            try {
                executor.execute(this::drainQueue);
            } catch (TaskRejectedException ignored) {
                return;
            }
        }
    }

    @Scheduled(
            fixedDelayString = "#{@analysisSweepIntervalMillis}",
            initialDelayString = "0")
    void sweep() {
        // Python 풀의 index 0 역할이다. maintenance tick은 이 단일 메서드만 소유한다.
        for (AnalysisWorker worker : workers) {
            sweep(worker::sweep);
        }
        // 코칭이 끝나면 지우기로 한 영상(practice.start). 분석을 닫는 일이 실패해도 돈다.
        videoPurge.ifAvailable(purge -> sweep(purge::run));
    }

    private void sweep(Runnable task) {
        try {
            task.run();
        } catch (Exception exception) {
            LOGGER.log(Level.WARNING, "analysis maintenance sweep failed", exception);
            failureReporter.report(
                    exception,
                    new FailureContext("AnalysisWorkerScheduler.sweep"));
        }
    }

    private void drainQueue() {
        do {
            drainOnce();
        } while (added.getAndSet(false) && !drain.stopping());
    }

    private void drainOnce() {
        for (AnalysisWorker worker : workers) {
            try {
                // 일감이 있는 동안은 대기하지 않는다.
                ScheduledTaskLog.drain("AnalysisWorkerScheduler.drainQueue", () -> !drain.stopping() && worker.runOnce());
            } catch (Exception exception) {
                LOGGER.log(Level.WARNING, "analysis worker cycle failed", exception);
                failureReporter.report(
                        exception,
                        new FailureContext("AnalysisWorkerScheduler.cycle"));
            }
        }
    }

    /** 문맥이 닫히기 시작하면(빈을 닫기 전) 새 작업을 받지 않고 기한을 센다. 기억·나누기 워커, HTTP 마무리와 같은 시간에 기다린다. */
    @EventListener(ContextClosedEvent.class)
    void stopTaking() {
        drain.stopTaking();
    }

    /**
     * 끊긴 분석이 대기로 돌아갈 때까지 기다린다. 워커와 그 DB 풀은 이 빈이 만들어질 때 이미 서 있으므로 Spring 은 이 빈을 DB 풀보다
     * 먼저 닫는다 — 반납할 때 DB 가 열려 있다({@code WorkerShutdownReleaseIT}).
     */
    @PreDestroy
    void shutdown() {
        drain.awaitReleased();
    }

    private static long positiveMillis(double seconds) {
        if (!(seconds > 0)) {
            throw new IllegalStateException("analysis worker settings must be positive");
        }
        return Math.max(1L, Math.round(seconds * 1000d));
    }
}
