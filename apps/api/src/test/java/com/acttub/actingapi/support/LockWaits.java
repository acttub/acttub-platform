package com.acttub.actingapi.support;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.springframework.jdbc.core.JdbcTemplate;

/** 겹친 두 트랜잭션을 시험할 때 한쪽이 잠금 뒤에서 기다리기 시작하는 순간을 잡는다. */
public final class LockWaits {
    private LockWaits() {
    }

    /**
     * 이 DB 에서 잠금을 기다리는 문장이 생길 때까지 기다렸다가 그 문장을 낸다. 부르는 쪽이 트랜잭션을 연 채여도 되게 다른 스레드의
     * 연결로 본다 — 한 트랜잭션 안에서는 {@code pg_stat_activity} 가 처음 읽은 값에 멈춰 있다.
     */
    public static String await(JdbcTemplate jdbc) {
        return CompletableFuture.supplyAsync(() -> {
            Instant deadline = Instant.now().plus(Duration.ofSeconds(10));
            while (Instant.now().isBefore(deadline)) {
                List<String> waiting = jdbc.queryForList("""
                        SELECT lower(regexp_replace(query, '\\s+', ' ', 'g')) FROM pg_stat_activity
                        WHERE datname=current_database() AND wait_event_type='Lock'
                        """, String.class);
                if (!waiting.isEmpty()) {
                    return waiting.getFirst().strip();
                }
                try {
                    Thread.sleep(10);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }
            throw new AssertionError("잠금 뒤에서 기다리는 문장이 없다");
        }).join();
    }
}
