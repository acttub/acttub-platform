package com.acttub.actingapi.coaching.memory.adapter.sched;

import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.acttub.actingapi.coaching.memory.app.ActorMemoryUpdateWorker;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.ScheduledTaskLog;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 기억 갱신 큐를 비운다. Python은 lifespan에서 {@code memory_worker.start()}를 부른다
 * ({@code app.py:create_app}).
 *
 * <p>주기 청소가 없어 sweep은 두지 않는다 — Python의
 * {@code memory_worker.py:MemoryUpdateWorker.sweep}도 빈 메서드이고, 분석이 쓰던 작업
 * 풀을 그대로 쓰기 위한 자리일 뿐이다.
 *
 * <p>스위치를 분석 워커와 공유한다. "이 프로세스가 뒤에서 도는 일의 주인인가"가 하나의 질문이다. 스위치를
 * 나누면 한쪽만 켠 프로세스가 생겨 두 소비자가 같은 잡을 나눠 집는다 — 워커를 늘렸을 때 스위치가 따라가지 못해
 * 비결정적으로 깨진 전례가 이미 있다. 옛 {@code external_operations} 큐를 비우던 워커는 SOMA-1140 에서 지웠다.
 *
 * <p>끌 때(배포)는 분석 워커와 같다 — 새 작업을 집지 않고 하던 갱신을 {@code ANALYSIS_WORKER_DRAIN_SEC} 까지 기다린 뒤 인터럽트하고,
 * 끊긴 작업은 워커가 대기로 돌려 다음 서버가 lease(5분)를 기다리지 않고 이어 받는다(SOMA-1332).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        name = "ANALYSIS_WORKER_ENABLED",
        havingValue = "true",
        matchIfMissing = true)
class MemoryWorkerScheduler {
    private static final Logger LOGGER =
            Logger.getLogger(MemoryWorkerScheduler.class.getName());

    /** 0.1.0 회차의 갱신은 {@code ai_jobs} 를 집는다(practice.memory). */
    private final ActorMemoryUpdateWorker actorWorker;
    private final ThreadPoolTaskExecutor executor;
    private final FailureReporter failureReporter;
    private final long drainMillis;
    private volatile boolean stopping;
    private volatile long drainDeadline;

    MemoryWorkerScheduler(
            ObjectProvider<ActorMemoryUpdateWorker> actorWorker,
            @Qualifier("memoryWorkerExecutor") ThreadPoolTaskExecutor executor,
            FailureReporter failureReporter,
            @Value("${ANALYSIS_WORKER_DRAIN_SEC:20}") double drainSeconds) {
        this.actorWorker = actorWorker.getIfAvailable();
        this.executor = executor;
        this.failureReporter = failureReporter;
        this.drainMillis = positiveMillis(drainSeconds);
    }

    /** Python이 concurrency를 1로 고정한다 — 연습 몇 번에 한 번만 잡이 생겨 밀리지 않는다. */
    @Bean("memoryWorkerExecutor")
    static ThreadPoolTaskExecutor memoryWorkerExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("memory-worker-");
        executor.setDaemon(true);
        // Spring 이 끌 때 풀을 건드리지 않게 한다. 기다림(awaitTermination)은 없다 — 기다리고 끊는 것은 shutdown() 이 한다.
        executor.setWaitForTasksToCompleteOnShutdown(true);
        return executor;
    }

    @Bean("memoryWorkerPollIntervalMillis")
    static Long memoryWorkerPollIntervalMillis(
            @Value("${ANALYSIS_WORKER_POLL_INTERVAL_SEC:2.0}") double seconds) {
        return positiveMillis(seconds);
    }

    private static long positiveMillis(double seconds) {
        if (!(seconds > 0)) {
            throw new IllegalStateException("memory worker settings must be positive");
        }
        return Math.max(1L, Math.round(seconds * 1000d));
    }

    @Scheduled(
            fixedDelayString = "#{@memoryWorkerPollIntervalMillis}",
            initialDelayString = "0")
    void poll() {
        if (stopping || actorWorker == null || executor.getActiveCount() > 0) {
            return;
        }
        try {
            executor.execute(this::drainQueue);
        } catch (TaskRejectedException ignored) {
            // 이미 돌고 있으면 다음 폴에서 다시 본다.
        }
    }

    private void drainQueue() {
        long started = System.nanoTime();
        int processed = 0;
        try {
            // 말이 끊긴 열린 회차를 10분에 한 번 본다(SOMA-603).
            actorWorker.sweepIdle();
            actorWorker.closeAbandoned();
            while (!stopping && actorWorker.runOnce()) {
                // 일감이 있는 동안은 대기하지 않는다.
                processed++;
            }
        } catch (Exception exception) {
            // 기억 갱신이 실패해도 연습은 정상이다. 큐만 비우고 넘어간다.
            LOGGER.log(Level.WARNING, "memory worker cycle failed", exception);
            failureReporter.report(
                    exception,
                    new FailureContext("MemoryWorkerScheduler.cycle"));
        } finally {
            ScheduledTaskLog.drained("MemoryWorkerScheduler.drainQueue", processed, started);
        }
    }

    /** 문맥이 닫히기 시작하면 새 작업을 받지 않고 기다리기 시작한다. 분석 워커·HTTP 마무리와 같은 시간에 기다린다. */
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
        Thread.ofVirtual().name("memory-worker-cutoff").start(() -> cutOffAtDeadline(pool));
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

    /** 기다릴 시간이 지나도 남은 갱신은 인터럽트하고, 워커가 그 작업을 대기로 돌릴 짧은 시간을 준다. DB 풀보다 먼저 닫힌다. */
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
}
