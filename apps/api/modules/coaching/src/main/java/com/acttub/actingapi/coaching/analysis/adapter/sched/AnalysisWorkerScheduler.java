package com.acttub.actingapi.coaching.analysis.adapter.sched;

import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.acttub.actingapi.coaching.analysis.app.AnalysisWorker;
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
 * <p>끌 때(배포)는 새 작업을 집지 않고 하던 분석을 {@code ANALYSIS_WORKER_DRAIN_SEC} 까지 기다린 뒤 인터럽트한다. 끊긴 작업은
 * 워커가 대기로 돌려 다음 서버가 lease(30분)를 기다리지 않고 이어 받는다(SOMA-1332, 대본 나누기의 {@code ScriptSplitScheduler} 와
 * 같은 규칙). 풀은 데몬 스레드라 이 스케줄러가 기다리지 않으면 하던 작업은 JVM 과 함께 사라지고 running 으로 남는다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        name = "ANALYSIS_WORKER_ENABLED",
        havingValue = "true",
        matchIfMissing = true)
class AnalysisWorkerScheduler {
    private static final Logger LOGGER =
            Logger.getLogger(AnalysisWorkerScheduler.class.getName());

    /**
      * 지금은 0.1.0 의 {@code ai_jobs} 를 집는 워커 하나다 (practice.analyze). 옛 {@code external_operations} 를 집던
      * 워커는 SOMA-1140 에서 지웠다.
      */
    private final java.util.List<AnalysisWorker> workers;
    private final ThreadPoolTaskExecutor executor;
    private final FailureReporter failureReporter;
    private final long drainMillis;
    private volatile boolean stopping;
    private volatile long drainDeadline;

    AnalysisWorkerScheduler(
            ObjectProvider<AnalysisWorker> worker,
            @Qualifier("analysisWorkerExecutor") ThreadPoolTaskExecutor executor,
            FailureReporter failureReporter,
            // compose stop_grace_period(40초) 안에서 HTTP 마무리와 겹쳐 기다리고 반납할 시간을 남긴다.
            @org.springframework.beans.factory.annotation.Value(
                    "${ANALYSIS_WORKER_DRAIN_SEC:20}") double drainSeconds) {
        this.workers = worker.orderedStream().toList();
        this.executor = executor;
        this.failureReporter = failureReporter;
        this.drainMillis = positiveMillis(drainSeconds);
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

    @Scheduled(
            fixedDelayString = "#{@analysisWorkerPollIntervalMillis}",
            initialDelayString = "0")
    void poll() {
        if (stopping || workers.isEmpty()) {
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
            try {
                worker.sweep();
            } catch (Exception exception) {
                LOGGER.log(Level.WARNING, "analysis maintenance sweep failed", exception);
                failureReporter.report(
                        exception,
                        new FailureContext("AnalysisWorkerScheduler.sweep"));
            }
        }
    }

    private void drainQueue() {
        for (AnalysisWorker worker : workers) {
            try {
                // 일감이 있는 동안은 대기하지 않는다.
                ScheduledTaskLog.drain("AnalysisWorkerScheduler.drainQueue", () -> !stopping && worker.runOnce());
            } catch (Exception exception) {
                LOGGER.log(Level.WARNING, "analysis worker cycle failed", exception);
                failureReporter.report(
                        exception,
                        new FailureContext("AnalysisWorkerScheduler.cycle"));
            }
        }
    }

    /**
     * 문맥이 닫히기 시작하면(빈을 닫기 전) 새 작업을 받지 않고 기다리기 시작한다. 기억 워커·HTTP 마무리와 같은 시간에 기다리게
     * 하려는 것이다 — 빈을 닫을 때 시작하면 닫는 차례대로 하나씩 기다려 stop_grace_period 를 넘긴다.
     */
    @EventListener(ContextClosedEvent.class)
    void stopTaking() {
        if (stopping) {
            return;
        }
        stopping = true;
        drainDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(drainMillis);
        ThreadPoolExecutor pool = executor.getThreadPoolExecutor();
        pool.shutdown();
        // 기한이 되면 그때 끊는다. @PreDestroy 는 HTTP 마무리(최대 30초)와 먼저 닫히는 빈의 반납 대기가 끝난 뒤에 와서, 거기서 끊으면
        // 늦고 워커마다 엇갈려 stop_grace_period 를 넘길 수 있다.
        Thread.ofVirtual().name("analysis-worker-cutoff").start(() -> cutOffAtDeadline(pool));
    }

    private void cutOffAtDeadline(ThreadPoolExecutor pool) {
        try {
            if (!pool.awaitTermination(drainDeadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                pool.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            pool.shutdownNow();
        }
    }

    /**
     * 기다릴 시간이 지나도 남은 분석은 인터럽트하고, 워커가 그 작업을 대기로 돌릴 짧은 시간을 준다. 워커와 그 DB 풀은 이 빈이 만들어질
     * 때 이미 서 있으므로 Spring 은 이 빈을 DB 풀보다 먼저 닫는다 — 반납할 때 DB 가 열려 있다({@code WorkerShutdownReleaseIT}).
     */
    @PreDestroy
    void shutdown() {
        stopTaking();
        ThreadPoolExecutor pool = executor.getThreadPoolExecutor();
        try {
            if (!pool.awaitTermination(drainDeadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                pool.shutdownNow();
                pool.awaitTermination(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException interrupted) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static long positiveMillis(double seconds) {
        if (!(seconds > 0)) {
            throw new IllegalStateException("analysis worker settings must be positive");
        }
        return Math.max(1L, Math.round(seconds * 1000d));
    }
}
