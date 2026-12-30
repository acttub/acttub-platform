package com.acttub.actingapi.notification.push.adapter.sched;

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
 * 요청 안에서 생긴 알림(새 1:1 메시지, 초대 보상)을 요청이 끝난 뒤에 보내는 실행기. 푸시 서버가 느리면 보내기 하나가 수십 초 걸리므로
 * 요청 스레드에서 보내지 않는다.
 *
 * <p>줄이 {@link #QUEUE} 를 넘으면 받지 않는다(부르는 쪽이 버리고 보고한다). 끌 때(배포)는 남은 것을 {@link #DRAIN} 까지 보내고
 * 버린다 — 알림은 최선 노력이다. HTTP 요청이 다 끝난 뒤에 빈을 닫으므로 그때부터 센다. 단말 조회에 DB 가 필요해 DB 보다 먼저 닫는다.
 */
@Component("pushBackground")
@DependsOn("entityManagerFactory")
class PushBackground implements Executor {
    static final int QUEUE = 200;
    private static final int THREADS = 2;
    private static final Duration DRAIN = Duration.ofSeconds(5);

    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(THREADS, THREADS, 0, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(QUEUE), Thread.ofPlatform().name("push-background-", 0).daemon(true).factory());
    private final DrainOnClose drain = new DrainOnClose(() -> pool, DRAIN, "push-background-cutoff");

    @Override
    public void execute(Runnable send) {
        pool.execute(send);
    }

    @PreDestroy
    void shutdown() {
        drain.awaitReleased();
    }
}
