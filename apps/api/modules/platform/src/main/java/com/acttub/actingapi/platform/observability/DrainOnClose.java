package com.acttub.actingapi.platform.observability;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 배포로 문맥이 닫힐 때 배경 워커 풀을 비운다(SOMA-930, SOMA-1332).
 *
 * <p>주인은 문맥이 닫히기 시작할 때({@code ContextClosedEvent}) {@link #stopTaking} 을 부른다. 그때부터 새 작업을 받지 않고
 * 기한을 센다. 기한이 되면 남은 일꾼을 인터럽트하고, 일꾼은 맡은 작업을 대기로 돌린다. 빈을 닫는 순서·HTTP 마무리와 상관없이 그
 * 시각에 끊어야 워커마다 기다림이 쌓이지 않고 compose {@code stop_grace_period}(40초) 안에 든다.
 *
 * <p>주인은 {@code @PreDestroy} 에서 {@link #awaitReleased} 를 불러 반납이 끝날 때까지 DB 풀이 닫히지 않게 한다. 풀은 데몬
 * 스레드라 기다리지 않으면 하던 작업이 JVM 과 함께 사라지고 running 으로 남는다.
 */
public final class DrainOnClose {
    /** 인터럽트된 일꾼이 작업을 반납할 짧은 시간. */
    private static final Duration RELEASE_GRACE = Duration.ofSeconds(5);

    private final Supplier<? extends ExecutorService> pool;
    private final Duration drain;
    private final String cutoffThreadName;
    private volatile boolean stopping;
    private volatile long deadline;

    /** {@code pool} 은 끌 때 한 번 꺼낸다 — 스프링 실행기는 빈이 서기 전에는 풀이 없다. */
    public DrainOnClose(Supplier<? extends ExecutorService> pool, Duration drain, String cutoffThreadName) {
        this.pool = pool;
        this.drain = drain;
        this.cutoffThreadName = cutoffThreadName;
    }

    /** 끄기 시작했으면 참이다. 주인은 새 작업을 집지 않는다. */
    public boolean stopping() {
        return stopping;
    }

    /** 새 작업을 받지 않고 기한을 세기 시작한다. 두 번째부터는 아무것도 하지 않는다. */
    public synchronized void stopTaking() {
        if (stopping) {
            return;
        }
        stopping = true;
        deadline = System.nanoTime() + drain.toNanos();
        ExecutorService executor = pool.get();
        executor.shutdown();
        Thread.ofVirtual().name(cutoffThreadName).start(() -> cutOffAtDeadline(executor));
    }

    /** 기한까지 기다리고, 남은 일꾼은 끊은 뒤 반납할 시간을 준다. */
    public void awaitReleased() {
        stopTaking();
        ExecutorService executor = pool.get();
        try {
            if (!awaitDeadline(executor)) {
                executor.shutdownNow();
                executor.awaitTermination(RELEASE_GRACE.toNanos(), TimeUnit.NANOSECONDS);
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private void cutOffAtDeadline(ExecutorService executor) {
        try {
            if (!awaitDeadline(executor)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private boolean awaitDeadline(ExecutorService executor) throws InterruptedException {
        return executor.awaitTermination(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
    }
}
