package com.acttub.actingapi.support;

import java.time.Duration;
import java.util.Locale;

import org.awaitility.Awaitility;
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
        return await(jdbc, "");
    }

    /** 첫 조회부터 별도 스레드로 잠금을 확인한다. 공백을 하나로 모은 소문자 SQL에서 찾는다. */
    public static String await(JdbcTemplate jdbc, String fragment) {
        return Awaitility.await("잠금 뒤에서 기다리는 SQL " + fragment)
                .pollDelay(Duration.ZERO)
                .pollInterval(Duration.ofMillis(10))
                .atMost(Duration.ofSeconds(10))
                .until(() -> jdbc.queryForList("""
                        SELECT query FROM pg_stat_activity
                        WHERE datname=current_database() AND wait_event_type='Lock'
                        """, String.class).stream()
                        .map(sql -> sql.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT))
                        .filter(sql -> sql.contains(fragment))
                        .findFirst().orElse(null), sql -> sql != null);
    }
}
