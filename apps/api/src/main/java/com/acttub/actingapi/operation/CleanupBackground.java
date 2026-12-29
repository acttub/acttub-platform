package com.acttub.actingapi.operation;

import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import com.acttub.actingapi.platform.observability.DrainOnClose;
import jakarta.annotation.PreDestroy;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Component;

/**
 * 방금 장부에 올린 정리를 요청이 끝난 뒤에 처음 시도하는 실행기. 저장소는 파일 하나를 지우는 데 0.2초쯤 걸려, 대본 하나를 지울 때 녹음 수만큼
 * 기다리게 된다.
 *
 * <p>줄이 {@link #QUEUE} 를 넘거나 서버가 꺼지면 시도하지 않는다. 장부에 남아 있어 {@link AccountCleanup#runDue} 가 지운다.
 */
@Component("cleanupBackground")
@DependsOn("entityManagerFactory")
class CleanupBackground implements Executor {
    static final int QUEUE = 500;
    private static final int THREADS = 4;
    private static final Duration DRAIN = Duration.ofSeconds(5);

    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(THREADS, THREADS, 0, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(QUEUE), Thread.ofPlatform().name("cleanup-background-", 0).daemon(true).factory(),
            new ThreadPoolExecutor.DiscardPolicy());
    private final DrainOnClose drain = new DrainOnClose(() -> pool, DRAIN, "cleanup-background-cutoff");

    @Override
    public void execute(Runnable attempt) {
        pool.execute(attempt);
    }

    @PreDestroy
    void shutdown() {
        drain.awaitReleased();
    }
}
