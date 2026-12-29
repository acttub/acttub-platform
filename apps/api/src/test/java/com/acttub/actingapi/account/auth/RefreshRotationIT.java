package com.acttub.actingapi.account.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import com.acttub.actingapi.account.auth.app.AuthRepository;
import com.acttub.actingapi.account.auth.app.JwtService;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
    "JWT_SECRET=회전-비ASCII-secret",
    "spring.datasource.hikari.connection-init-sql=SET lock_timeout='3s'",
    "spring.jpa.properties.hibernate.session_factory.statement_inspector="
            + "com.acttub.actingapi.account.auth.RefreshRotationIT$RecordingInspector"
})
@AutoConfigureMockMvc
class RefreshRotationIT {
    public static class RecordingInspector implements StatementInspector {
        private static final List<String> STATEMENTS =
                Collections.synchronizedList(new ArrayList<>());

        @Override
        public String inspect(String sql) {
            STATEMENTS.add(sql);
            return sql;
        }

        static void clear() {
            STATEMENTS.clear();
        }

        static List<String> refreshStatements() {
            synchronized (STATEMENTS) {
                return STATEMENTS.stream()
                        .map(sql -> sql.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT))
                        .filter(sql -> sql.contains("refresh_tokens"))
                        .toList();
            }
        }
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtService jwt;

    @Autowired
    AuthRepository store;

    @Autowired
    MockMvc mvc;

    @Autowired
    DataSource dataSource;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
    }

    @Test
    @DisplayName("갱신은 잠그고 넣고 바꾸는 세 문장이다. 응답을 못 받아 다시 온 토큰은 다음 토큰까지 잠근 뒤 버리고 새로 준다")
    void rotationKeepsTheLockedSqlOrderAndRoundTripBudget() {
        UUID user = insertUser();
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        store.issueRefresh(user, hash(1), now.plusSeconds(3600), "old-device", now);

        RecordingInspector.clear();
        assertThat(rotate(1, 2, now.plusSeconds(1)).id()).isNotNull();
        List<String> normal = RecordingInspector.refreshStatements();
        assertThat(normal).hasSize(3);
        assertThat(normal.get(0)).startsWith("select ").contains(" from refresh_tokens ").endsWith("for update of rte1_0");
        assertThat(normal.get(1)).startsWith("insert into refresh_tokens");
        assertThat(normal.get(2)).startsWith("update refresh_tokens");

        RecordingInspector.clear();
        assertThat(rotate(1, 3, now.plusSeconds(2)).id()).isNotNull();
        List<String> again = RecordingInspector.refreshStatements();
        assertThat(again).hasSize(5);
        assertThat(again.subList(0, 2)).allSatisfy(sql -> assertThat(sql).startsWith("select ").endsWith("for update of rte1_0"));
        assertThat(again.get(2)).startsWith("insert into refresh_tokens");
        assertThat(again.subList(3, 5)).allSatisfy(sql -> assertThat(sql).startsWith("update refresh_tokens"));
    }

    @Test
    @DisplayName("갱신 응답을 못 받은 앱이 옛 토큰으로 다시 오면, 안 쓰인 새 토큰을 버리고 새로 준다. 몇 번을 되풀이해도 되고 다른 기기는 그대로다")
    void aClientThatLostTheResponseGetsAnotherToken() {
        UUID user = insertUser();
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        store.issueRefresh(user, hash(1), now.plusSeconds(3600), "phone", now);
        store.issueRefresh(user, hash(9), now.plusSeconds(3600), "tablet", now);

        rotate(1, 2, now.plusSeconds(1));
        assertThat(rotate(1, 3, now.plusSeconds(2)).reused()).isFalse();
        assertThat(rotate(1, 4, now.plusSeconds(3)).reused()).isFalse();

        assertThat(live(user)).containsExactlyInAnyOrder(hash(4), hash(9));
        assertThat(store.getRefresh(hash(2)).discardedAt()).isEqualTo(now.plusSeconds(2));
        assertThat(store.getRefresh(hash(3)).discardedAt()).isEqualTo(now.plusSeconds(3));
        assertThat(store.getRefresh(hash(3)).replacedById()).as("버린 토큰도 대신 준 토큰에 이어 둔다")
                .isEqualTo(store.getRefresh(hash(4)).id());
        assertThat(rotate(4, 5, now.plusSeconds(4)).id()).as("새로 받은 토큰은 그대로 쓴다").isNotNull();
    }

    @Test
    @DisplayName("새 토큰이 이미 쓰였는데 옛 토큰이 다시 오면 그 회원의 토큰을 모두 끊는다")
    void anOldTokenAfterItsSuccessorWasUsedRevokesEverything() {
        UUID user = insertUser();
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        store.issueRefresh(user, hash(1), now.plusSeconds(3600), null, now);
        store.issueRefresh(user, hash(9), now.plusSeconds(3600), "tablet", now);
        rotate(1, 2, now.plusSeconds(1));
        rotate(2, 3, now.plusSeconds(2));

        RecordingInspector.clear();
        AuthRepository.Rotation reused = rotate(1, 4, now.plusSeconds(3));

        assertThat(reused).isEqualTo(new AuthRepository.Rotation(null, true));
        assertThat(RecordingInspector.refreshStatements())
                .as("토큰 둘 잠그기, 그 세션의 마지막 토큰 찾아 읽기, 모두 끊기, 남은 것이 있는지 보기").hasSize(6);
        assertThat(live(user)).isEmpty();
    }

    @Test
    @DisplayName("모두 끊을 때 그 회원의 푸시 토큰도 지운다. 다른 회원의 것은 그대로다")
    void revokingEverythingAlsoRemovesThePushTokens() {
        UUID user = insertUser();
        UUID other = insertUser();
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        store.issueRefresh(user, hash(1), now.plusSeconds(3600), null, now);
        rotate(1, 2, now.plusSeconds(1));
        rotate(2, 3, now.plusSeconds(2));
        insertPushToken(user, "phone");
        insertPushToken(user, "unknown");
        insertPushToken(other, "other");

        assertThat(rotate(1, 4, now.plusSeconds(3)).reused()).isTrue();

        assertThat(pushTokens(user)).isEmpty();
        assertThat(pushTokens(other)).containsExactly("other");
    }

    @Test
    @DisplayName("이미 끝난 세션의 토큰이 다시 오면 거절만 한다. 그 뒤에 새로 한 로그인과 푸시 토큰은 그대로다")
    void tokensOfAnEndedSessionLeaveTheNewLoginAlone() {
        UUID user = insertUser();
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        store.issueRefresh(user, hash(1), now.plusSeconds(3600), null, now);
        rotate(1, 2, now.plusSeconds(1));
        rotate(1, 3, now.plusSeconds(2));
        rotate(3, 4, now.plusSeconds(3));
        assertThat(rotate(2, 5, now.plusSeconds(4)).reused()).isTrue();
        store.issueRefresh(user, hash(9), now.plusSeconds(3600), null, now.plusSeconds(5));
        insertPushToken(user, "phone");

        for (int ended : new int[] {1, 2, 3, 4}) {
            assertThat(rotate(ended, 6, now.plusSeconds(6))).isEqualTo(new AuthRepository.Rotation(null, false));
        }

        assertThat(live(user)).containsExactly(hash(9));
        assertThat(pushTokens(user)).containsExactly("phone");
    }

    @Test
    @DisplayName("모두 끊는 동안 겹친 갱신이 새 토큰을 넣고 커밋해도 그 토큰까지 끊는다")
    void revokingEverythingAlsoCatchesATokenIssuedMeanwhile() throws Exception {
        UUID user = insertUser();
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        store.issueRefresh(user, hash(1), now.plusSeconds(3600), null, now);
        rotate(1, 2, now.plusSeconds(1));
        rotate(2, 3, now.plusSeconds(2));
        ExecutorService pool = Executors.newSingleThreadExecutor();

        try (Connection overlapping = dataSource.getConnection()) {
            overlapping.setAutoCommit(false);
            try (PreparedStatement insert = overlapping.prepareStatement("""
                            INSERT INTO refresh_tokens(id,user_id,token_hash,issued_at,expires_at)
                            VALUES (?,?,?,now(),now() + interval '1 hour')
                            """);
                    PreparedStatement replace = overlapping.prepareStatement(
                            "UPDATE refresh_tokens SET revoked_at=now(),replaced_by_id=? WHERE token_hash=?")) {
                UUID next = UUID.randomUUID();
                insert.setObject(1, next);
                insert.setObject(2, user);
                insert.setString(3, hash(4));
                insert.executeUpdate();
                replace.setObject(1, next);
                replace.setString(2, hash(3));
                replace.executeUpdate();
            }

            Future<AuthRepository.Rotation> reused = pool.submit(() -> rotate(1, 5, now.plusSeconds(3)));
            try {
                assertThat(awaitRefreshLockWait("UPDATE")).isTrue();
            } finally {
                overlapping.commit();
            }

            assertThat(reused.get(5, TimeUnit.SECONDS)).isEqualTo(new AuthRepository.Rotation(null, true));
        } finally {
            pool.shutdownNow();
        }
        assertThat(live(user)).isEmpty();
    }

    @Test
    @DisplayName("버린 토큰이 나타나면 두 곳이 같은 세션을 쥔 것이라 그 회원의 토큰을 모두 끊는다")
    void aDiscardedTokenRevokesEverything() {
        UUID user = insertUser();
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        store.issueRefresh(user, hash(1), now.plusSeconds(3600), null, now);
        rotate(1, 2, now.plusSeconds(1));
        rotate(1, 3, now.plusSeconds(2));

        assertThat(rotate(2, 4, now.plusSeconds(3))).isEqualTo(new AuthRepository.Rotation(null, true));
        assertThat(live(user)).isEmpty();
    }

    @Test
    @DisplayName("로그아웃으로 끊은 세션의 옛 토큰이 다시 와도 새 토큰을 주지 않는다. 다른 기기는 그대로다")
    void anOldTokenOfALoggedOutSessionGetsNothing() {
        UUID user = insertUser();
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        store.issueRefresh(user, hash(1), now.plusSeconds(3600), "phone", now);
        store.issueRefresh(user, hash(9), now.plusSeconds(3600), "tablet", now);
        rotate(1, 2, now.plusSeconds(1));
        assertThat(store.revoke(hash(2), now.plusSeconds(2))).isTrue();

        assertThat(rotate(1, 3, now.plusSeconds(3))).isEqualTo(new AuthRepository.Rotation(null, false));
        assertThat(live(user)).containsExactly(hash(9));
    }

    @Test
    @DisplayName("로그아웃에 이미 바뀐 토큰이 오면 이어진 토큰을 따라가 살아 있는 하나를 폐기한다. 다른 기기는 그대로다")
    void revokingAReplacedTokenRevokesTheLiveOne() {
        UUID user = insertUser();
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        store.issueRefresh(user, hash(1), now.plusSeconds(3600), "phone", now);
        store.issueRefresh(user, hash(9), now.plusSeconds(3600), "tablet", now);
        rotate(1, 2, now.plusSeconds(1));
        rotate(2, 3, now.plusSeconds(2));

        assertThat(store.revoke(hash(1), now.plusSeconds(3))).isTrue();
        assertThat(live(user)).containsExactly(hash(9));
        assertThat(store.getRefresh(hash(3)).revokedAt()).isEqualTo(now.plusSeconds(3));
        assertThat(store.revoke(hash(1), now.plusSeconds(4))).as("두 번째는 폐기할 것이 없다").isFalse();
    }

    @Test
    @DisplayName("로그아웃에 버린 토큰이 와도 대신 준 토큰을 폐기한다. 다른 기기는 그대로다")
    void revokingADiscardedTokenRevokesTheLiveOne() {
        UUID user = insertUser();
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        store.issueRefresh(user, hash(1), now.plusSeconds(3600), "phone", now);
        store.issueRefresh(user, hash(9), now.plusSeconds(3600), "tablet", now);
        rotate(1, 2, now.plusSeconds(1));
        rotate(1, 3, now.plusSeconds(2));

        assertThat(store.revoke(hash(2), now.plusSeconds(3))).isTrue();
        assertThat(live(user)).containsExactly(hash(9));
    }

    @Test
    @DisplayName("갱신을 수천 번 거친 세션이어도 옛 토큰을 다시 받거나 로그아웃할 때의 문장 수는 그대로다")
    void aLongSessionIsFollowedInOneStatement() {
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        UUID user = insertUser();
        insertSession(user, 3_000, now);

        RecordingInspector.clear();
        assertThat(store.rotate(step(1), hash(9), now.plusSeconds(7200), null, now.plusSeconds(1)).reused()).isTrue();
        assertThat(RecordingInspector.refreshStatements()).hasSize(6);
        assertThat(live(user)).isEmpty();

        RecordingInspector.clear();
        assertThat(store.rotate(step(1), hash(9), now.plusSeconds(7200), null, now.plusSeconds(2)))
                .as("끝난 세션은 거절만 한다").isEqualTo(new AuthRepository.Rotation(null, false));
        assertThat(RecordingInspector.refreshStatements()).hasSize(4);
    }

    @Test
    @DisplayName("갱신을 수천 번 거친 세션의 첫 토큰으로 로그아웃해도 마지막 토큰을 한 번에 찾아 폐기한다")
    void loggingOutOfALongSessionFindsItsLastToken() {
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        UUID user = insertUser();
        insertSession(user, 3_000, now);

        RecordingInspector.clear();
        assertThat(store.revoke(step(1), now.plusSeconds(1))).isTrue();
        assertThat(RecordingInspector.refreshStatements()).hasSize(5);
        assertThat(live(user)).isEmpty();
    }

    @Test
    @DisplayName("1만 번 넘게 갱신한 세션의 첫 토큰이 다시 오면 마지막을 찾지 않고 그 회원의 토큰을 모두 끊는다")
    void aTokenTooFarBehindEndsEverySession() {
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        UUID user = insertUser();
        insertSession(user, 10_100, now);

        assertThat(store.rotate(step(1), hash(9), now.plusSeconds(7200), null, now.plusSeconds(1)))
                .isEqualTo(new AuthRepository.Rotation(null, true));
        assertThat(live(user)).isEmpty();
    }

    @Test
    @DisplayName("1만 번 넘게 갱신한 세션의 첫 토큰으로 로그아웃해도 그 회원의 토큰을 모두 끊는다")
    void loggingOutTooFarBehindEndsEverySession() {
        Instant now = Instant.parse("2026-09-01T08:00:00Z");
        UUID user = insertUser();
        insertSession(user, 10_100, now);

        assertThat(store.revoke(step(1), now.plusSeconds(1))).isTrue();
        assertThat(live(user)).isEmpty();
    }

    @Test
    @DisplayName("같은 토큰으로 두 갱신이 겹치면 둘 다 토큰을 받고, 살아 있는 토큰은 나중 것 하나다")
    void simultaneousRefreshesBothSucceedAndLeaveOneLiveToken() throws Exception {
        UUID user = insertUser();
        var old = jwt.issueRefreshToken(user);
        store.issueRefresh(
                user,
                JwtService.hashToken(old.value()),
                old.expiresAt(),
                null,
                Instant.now());
        String json = "{\"refresh_token\":\"" + old.value() + "\"}";
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Callable<Integer> call = () -> {
                start.await();
                return mvc.perform(post("/v2/auth/refresh")
                                .contentType("application/json")
                                .content(json))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            };
            Future<Integer> first = pool.submit(call);
            Future<Integer> second = pool.submit(call);
            start.countDown();
            assertThat(List.of(first.get(), second.get())).containsExactly(200, 200);
        } finally {
            pool.shutdownNow();
        }
        assertThat(live(user)).hasSize(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE user_id=? AND discarded_at IS NOT NULL", Integer.class, user)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT bool_and(token_hash ~ '^[0-9a-f]{64}$') "
                        + "FROM refresh_tokens WHERE user_id=?",
                Boolean.class,
                user)).isTrue();
    }

    @Test
    void rotationActuallyWaitsForTheRefreshTokenRowLock() throws Exception {
        UUID user = insertUser();
        String oldHash = "4".repeat(64);
        Instant now = Instant.parse("2026-09-01T09:00:00Z");
        store.issueRefresh(user, oldHash, now.plusSeconds(3600), null, now);
        ExecutorService pool = Executors.newSingleThreadExecutor();

        try (Connection blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (PreparedStatement lock = blocker.prepareStatement("""
                    SELECT id
                    FROM refresh_tokens
                    WHERE token_hash=?
                    FOR UPDATE
                    """)) {
                lock.setString(1, oldHash);
                lock.executeQuery().close();
            }

            Future<AuthRepository.Rotation> waiting = pool.submit(() -> store.rotate(
                    oldHash,
                    "5".repeat(64),
                    now.plusSeconds(7200),
                    null,
                    now.plusSeconds(1)));
            try {
                assertThat(awaitRefreshLockWait("SELECT")).isTrue();
            } finally {
                blocker.rollback();
            }

            assertThat(waiting.get(5, TimeUnit.SECONDS).id()).isNotNull();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void issuingAndRotatingRecordOneActiveDayPerKoreanDate() {
        UUID user = insertUser();
        // 2026-09-01 16:30Z 는 한국 9/2 01:30 이다 — 접속일은 UTC 가 아니라 한국 날짜로 센다.
        Instant first = Instant.parse("2026-09-01T16:30:00Z");
        store.issueRefresh(user, "6".repeat(64), first.plusSeconds(86400L * 30), null, first);
        store.rotate("6".repeat(64), "7".repeat(64), first.plusSeconds(86400L * 30), null, first.plusSeconds(1800));
        Instant nextDay = Instant.parse("2026-09-02T23:00:00Z");
        store.rotate("7".repeat(64), "8".repeat(64), nextDay.plusSeconds(86400L * 30), null, nextDay);

        assertThat(jdbc.queryForList(
                "SELECT to_char(day,'YYYY-MM-DD') FROM user_active_days WHERE user_id=? ORDER BY day", String.class, user))
                .containsExactly("2026-09-02", "2026-09-03");
    }

    @Test
    void deactivatedAccountsGetNoActiveDay() {
        UUID user = insertUser();
        jdbc.update("UPDATE users SET status='deactivated',deactivated_at=now() WHERE id=?", user);
        Instant now = Instant.parse("2026-09-05T03:00:00Z");
        store.issueRefresh(user, "9".repeat(64), now.plusSeconds(3600), null, now);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM user_active_days WHERE user_id=?", Integer.class, user)).isZero();
    }

    private static String hash(int digit) {
        return Integer.toString(digit).repeat(64);
    }

    /** {@link #insertSession} 이 넣은 토큰의 해시. */
    private static String step(int step) {
        return "%064x".formatted(step);
    }

    /** 갱신을 거듭해 토큰이 이만큼 이어진 세션. 마지막 하나만 살아 있다. */
    private void insertSession(UUID user, int tokens, Instant now) {
        jdbc.update("""
                WITH session AS (
                    SELECT step, gen_random_uuid() AS id FROM generate_series(1, ?) AS step
                )
                INSERT INTO refresh_tokens(id, user_id, token_hash, issued_at, expires_at, revoked_at, replaced_by_id)
                SELECT token.id, ?::uuid, lpad(to_hex(token.step), 64, '0'), at, at + interval '1 hour',
                       CASE WHEN next.id IS NOT NULL THEN at END, next.id
                FROM session token
                LEFT JOIN session next ON next.step = token.step + 1
                CROSS JOIN (SELECT ?::timestamptz AS at) AS clock
                """, tokens, user, Timestamp.from(now));
    }

    private AuthRepository.Rotation rotate(int from, int to, Instant at) {
        return store.rotate(hash(from), hash(to), at.plusSeconds(7200), null, at);
    }

    /** 이 회원의 살아 있는 토큰. */
    private List<String> live(UUID user) {
        return jdbc.queryForList(
                "SELECT token_hash FROM refresh_tokens WHERE user_id=? AND revoked_at IS NULL", String.class, user);
    }

    private void insertPushToken(UUID user, String token) {
        jdbc.update("INSERT INTO push_tokens(user_id,token,platform) VALUES (?,?,'ios')", user, token);
    }

    private List<String> pushTokens(UUID user) {
        return jdbc.queryForList("SELECT token FROM push_tokens WHERE user_id=?", String.class, user);
    }

    private UUID insertUser() {
        UUID user = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", user);
        return user;
    }

    /** {@code refresh_tokens} 에서 잠금을 기다리는 그 종류의 문장이 생길 때까지 본다. */
    private boolean awaitRefreshLockWait(String statement) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        do {
            Integer waiting = jdbc.queryForObject("""
                    SELECT count(*)
                    FROM pg_stat_activity
                    WHERE datname=current_database()
                      AND wait_event_type='Lock'
                      AND query ILIKE ? || '%refresh_tokens%'
                    """, Integer.class, statement);
            if (waiting != null && waiting > 0) {
                return true;
            }
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        return false;
    }
}
