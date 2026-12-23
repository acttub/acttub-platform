package com.acttub.actingapi.flyway;

import static com.acttub.actingapi.flyway.FlywaySupport.connect;
import static com.acttub.actingapi.flyway.FlywaySupport.flywayFor;
import static com.acttub.actingapi.flyway.FlywaySupport.nextFreeVersion;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.acttub.actingapi.support.PostgresContainerSupport;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 마이그레이션이 표 잠금을 기다리는 시간은 {@code db/migration/beforeEachMigrate.sql} 이 기본으로 묶는다
 * (apps/api/CONTRACT.md §5-5).
 *
 * <p>잠금을 못 얻은 {@code ALTER TABLE} 은 기다리는 동안 그 표의 모든 읽기·쓰기를 뒤에 세운다. 기본값이
 * 없으면 마이그레이션 파일마다 {@code SET LOCAL lock_timeout} 을 기억해 써야 하고, 빠뜨린 파일은 배포 중
 * 그 표를 끝없이 막는다.
 */
class FlywayLockTimeoutTest {

    private static final String LOCK_NOT_AVAILABLE = "55P03";

    @TempDir
    Path extraMigrations;

    @Test
    @DisplayName("다른 트랜잭션이 표를 쥐고 있으면 lock_timeout 을 쓰지 않은 마이그레이션도 기다리지 않고 실패한다")
    void aBlockedMigrationGivesUpInsteadOfWaiting() throws Exception {
        String jdbcUrl = PostgresContainerSupport.createDatabase("flyway_lock_timeout");
        flywayFor(jdbcUrl).migrate();
        // 파일에 lock_timeout 이 없다 — 기본값이 없으면 이 문장은 잠금이 풀릴 때까지 기다린다.
        write("V" + nextFreeVersion() + "__lock_probe.sql",
                "ALTER TABLE public.users ADD COLUMN lock_probe_at timestamptz;\n");
        Flyway flyway = flywayFor(jdbcUrl, FlywaySupport.locationOf(extraMigrations));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection holder = connect(jdbcUrl)) {
            // 백업(pg_dump)이나 긴 읽기 트랜잭션이 쥐는 것과 같은 잠금이다.
            holder.setAutoCommit(false);
            try (Statement st = holder.createStatement()) {
                st.execute("LOCK TABLE public.users IN ACCESS SHARE MODE");
            }
            Future<?> migrate = executor.submit(flyway::migrate);
            try {
                migrate.get(30, TimeUnit.SECONDS);
                fail("잠금을 쥔 트랜잭션이 있는데 마이그레이션이 성공했다");
            } catch (TimeoutException exc) {
                fail("마이그레이션이 30초 넘게 잠금을 기다렸다 — beforeEachMigrate.sql 의 lock_timeout 이 걸리지 않았다");
            } catch (ExecutionException exc) {
                assertThat(sqlStates(exc)).as("잠금을 못 얻어 실패해야 한다").contains(LOCK_NOT_AVAILABLE);
            } finally {
                holder.rollback();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("기본 lock_timeout 은 마이그레이션 트랜잭션이 끝나면 사라져 앱 연결 풀에 남지 않는다")
    void theDefaultDoesNotLeakIntoThePool() throws Exception {
        assertThat(lockTimeoutsLeftInPool("flyway_lock_timeout_pool", "classpath:db/migration"))
                .containsOnly("0");
    }

    /** 반증 — 위 검사가 실제로 새는 설정을 본다. 콜백이 SET LOCAL 이 아니라 SET 이면 풀에 남는다. */
    @Test
    @DisplayName("반증 — 콜백이 세션 전체에 SET 하면 연결 풀에 남은 것이 보인다")
    void aSessionWideSetWouldLeak() throws Exception {
        write("V1__leak_probe.sql", "CREATE TABLE leak_probe (id int);\n");
        write("beforeEachMigrate.sql", "SET lock_timeout = '5s';\n");

        assertThat(lockTimeoutsLeftInPool("flyway_lock_timeout_leak", FlywaySupport.locationOf(extraMigrations)))
                .contains("5s");
    }

    /**
     * 앱과 같은 Hikari 풀로 마이그레이션한 뒤 풀의 연결을 모두 빌려 lock_timeout 을 읽는다. 풀 크기를 묶어 두어
     * Flyway 가 쓴 연결이 빠짐없이 다시 나온다.
     */
    private static Set<String> lockTimeoutsLeftInPool(String databaseName, String location) throws SQLException {
        int poolSize = 3;
        try (HikariDataSource pool = new HikariDataSource()) {
            pool.setJdbcUrl(PostgresContainerSupport.createDatabase(databaseName));
            pool.setUsername(PostgresContainerSupport.POSTGRES.getUsername());
            pool.setPassword(PostgresContainerSupport.POSTGRES.getPassword());
            pool.setMaximumPoolSize(poolSize);
            Flyway.configure().dataSource(pool).locations(location).load().migrate();

            List<Connection> borrowed = new ArrayList<>();
            Set<String> values = new HashSet<>();
            try {
                for (int i = 0; i < poolSize; i++) {
                    Connection connection = pool.getConnection();
                    borrowed.add(connection);
                    try (Statement st = connection.createStatement();
                            ResultSet rs = st.executeQuery("SHOW lock_timeout")) {
                        rs.next();
                        values.add(rs.getString(1));
                    }
                }
            } finally {
                for (Connection connection : borrowed) {
                    connection.close();
                }
            }
            return values;
        }
    }

    private void write(String fileName, String sql) throws Exception {
        Files.writeString(extraMigrations.resolve(fileName), sql, StandardCharsets.UTF_8);
    }

    private static List<String> sqlStates(Throwable thrown) {
        List<String> states = new ArrayList<>();
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                states.add(sql.getSQLState());
            }
        }
        return states;
    }
}
