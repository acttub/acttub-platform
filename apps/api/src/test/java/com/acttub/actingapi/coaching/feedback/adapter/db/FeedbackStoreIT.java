package com.acttub.actingapi.coaching.feedback.adapter.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.account.auth.app.AccountErasureStep;
import com.acttub.actingapi.account.auth.app.ClosingAccount;
import com.acttub.actingapi.coaching.practice.app.ErasedPracticeGroup;
import com.acttub.actingapi.coaching.practice.app.PracticeGroupErasureStep;
import com.acttub.actingapi.support.PostgresContainerSupport;
import com.acttub.actingapi.support.SqlRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 전에 받은 이탈 설문({@code practice_feedback})에 남은 일의 결과·잠금·문장 수를 실제 PostgreSQL 에서 고정한다 — 90일 연락처
 * 비우기, 게스트 이관, 탈퇴의 연락처 비우기, 연습 삭제의 넘기기.
 */
@SpringBootTest(properties = {
    "JWT_SECRET=test-secret",
    SqlRecorder.PROPERTY
})
class FeedbackStoreIT {

    @Value("${spring.datasource.url}")
    private String databaseUrl;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PostgresExitSurveys surveys;

    @Autowired
    PostgresFeedbackAccountErasure erasure;

    @Autowired
    PostgresFeedbackPracticeGroupPart groupPart;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final Instant now = Instant.parse("2026-11-27T03:00:00Z");
    private UUID user;
    private UUID other;
    private UUID keeper;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users CASCADE");
        user = user("active");
        other = user("active");
        keeper = user("active");
        SqlRecorder.STATEMENTS.get().clear();
    }

    // ---- 90일 연락처 비우기(purgeExpired) ----

    @Test
    @DisplayName("purgeExpired 는 접수한 지 90일이 지났고 연락처가 하나라도 있는 줄만 비운다. 꼭 90일째는 남긴다")
    void purgeExpiredClearsContactsOlderThanNinetyDays() {
        Instant cutoff = now.minus(Duration.ofDays(90));
        row(id(1), user, null, cutoff.minusSeconds(1), "a@example.test", "010");
        row(id(2), user, null, cutoff.minusSeconds(1), null, "010");
        row(id(3), user, null, cutoff.minusSeconds(1), null, null);
        row(id(4), user, null, cutoff, "b@example.test", null);

        assertThat(surveys.purgeExpired(now)).isEqualTo(2);
        assertThat(surveys.purgeExpired(now)).isZero();
        assertThat(jdbc.queryForList("""
                SELECT body || ':' || coalesce(contact_email,'-') || ':' || coalesce(contact_phone,'-') || ':' || (updated_at = ?)
                  FROM practice_feedback ORDER BY id
                """, String.class, timestamp(now)))
                .containsExactly("본문:-:-:true", "본문:-:-:true", "본문:-:-:false", "본문:b@example.test:-:false");
    }

    // ---- 이관(reassign) ----

    @Test
    @DisplayName("reassign 은 그 사람의 줄을 모두 회원에게 옮기고 고친 시각을 트랜잭션 시각으로 둔다. 다른 사람의 줄은 그대로다")
    void reassignMovesEveryRowOfThatUser() {
        row(id(1), user, null, now, null, null);
        row(id(2), user, null, now, "a@example.test", null);
        row(id(3), other, null, now, null, null);

        Instant[] started = new Instant[1];
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            started[0] = jdbc.queryForObject("SELECT now()", OffsetDateTime.class).toInstant();
            surveys.reassign(user, keeper);
        });

        assertThat(jdbc.queryForList("SELECT user_id FROM practice_feedback ORDER BY id", UUID.class))
                .containsExactly(keeper, keeper, other);
        assertThat(jdbc.queryForList("SELECT updated_at FROM practice_feedback WHERE user_id=?", OffsetDateTime.class, keeper))
                .extracting(OffsetDateTime::toInstant).containsOnly(started[0]);
        assertThat(jdbc.queryForObject("SELECT updated_at FROM practice_feedback WHERE id=?", OffsetDateTime.class, id(3))
                .toInstant()).isEqualTo(now);
    }

    // ---- 탈퇴(PostgresFeedbackAccountErasure) ----

    @Test
    @DisplayName("탈퇴의 erase 는 그 사람의 연락처가 있는 줄만 비운다")
    void accountErasureClearsContactsOfThatUser() {
        row(id(1), user, null, now, "a@example.test", null);
        row(id(2), user, null, now, null, null);
        row(id(3), other, null, now, "b@example.test", "010");

        List<UUID> keys = new TransactionTemplate(transactionManager).execute(tx -> erasure.erase(
                AccountErasureStep.PRACTICE_FEEDBACK, closing(user, now.plusNanos(1_500))));
        assertThat(keys).as("지울 객체 키가 없다").isEmpty();

        assertThat(jdbc.queryForList("""
                SELECT coalesce(contact_email,'-') || ':' || coalesce(contact_phone,'-') || ':'
                       || to_char(updated_at AT TIME ZONE 'UTC', 'HH24:MI:SS.US')
                  FROM practice_feedback ORDER BY id
                """, String.class))
                .containsExactly("-:-:03:00:00.000002", "-:-:03:00:00.000000",
                        "b@example.test:010:03:00:00.000000");
    }

    // ---- 연습 삭제(PostgresFeedbackPracticeGroupPart) ----

    @Test
    @DisplayName("연습 삭제의 erase 는 그 회차들의 줄을 모두(연락처가 없어도) 보관 계정에 넘기고 연락처를 비운다. 다른 회차와 회차 없는 줄은 그대로다")
    void practiceGroupErasureHandsOverTheGroupRows() {
        UUID first = practice(user);
        UUID second = practice(user);
        UUID outside = practice(user);
        row(id(1), user, first, now, "a@example.test", "010");
        row(id(2), user, second, now, null, null);
        row(id(3), user, outside, now, "b@example.test", null);
        row(id(4), user, null, now, "c@example.test", null);

        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> groupPart.erase(
                PracticeGroupErasureStep.PRACTICE_FEEDBACK,
                new ErasedPracticeGroup(user, first, List.of(first, second), keeper, now.plusSeconds(60))));

        assertThat(jdbc.queryForList("""
                SELECT (user_id = ?) || ':' || coalesce(contact_email,'-') || ':' || coalesce(contact_phone,'-') || ':'
                       || (updated_at = ?)
                  FROM practice_feedback ORDER BY id
                """, String.class, keeper, timestamp(now.plusSeconds(60))))
                .containsExactly("true:-:-:true", "true:-:-:true",
                        "false:b@example.test:-:false", "false:c@example.test:-:false");
    }

    // ---- 잠금 ----

    @Test
    @DisplayName("주인을 바꾸는 문장(연습 삭제의 넘기기)은 유니크 키의 칸을 고쳐 FOR UPDATE 세기라 바깥 FOR KEY SHARE 뒤에서 기다리고, 연락처 비우기는 FOR NO KEY UPDATE 세기라 지난다")
    void ownerChangesLockTheKeyAndContactPurgesDoNot() throws Exception {
        UUID practice = practice(user);
        row(id(1), user, practice, now, "a@example.test", null);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection probe = probe()) {
            lock(probe, id(1), "FOR KEY SHARE");
            pool.submit(() -> surveys.purgeExpired(now.plus(Duration.ofDays(91)))).get(20, TimeUnit.SECONDS);

            Future<?> blocked = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(tx ->
                    groupPart.erase(PracticeGroupErasureStep.PRACTICE_FEEDBACK,
                            new ErasedPracticeGroup(user, practice, List.of(practice), keeper, now))));
            String waiting = awaitStatementWaitingOn("practice_feedback");
            probe.rollback();

            assertThat(waiting.toLowerCase(Locale.ROOT)).startsWith("update practice_feedback");
            blocked.get(20, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT user_id FROM practice_feedback", UUID.class)).isEqualTo(keeper);
    }

    // ---- 문장 ----

    @Test
    @DisplayName("포트 메서드마다 나가는 문장의 수와 종류")
    void eachPortMethodSendsTheseStatements() {
        UUID practice = practice(user);
        assertThat(statementsOf(() -> surveys.purgeExpired(now))).containsExactly("update practice_feedback");
        assertThat(statementsOf(() -> new TransactionTemplate(transactionManager).execute(tx -> {
            surveys.reassign(other, keeper);
            return null;
        }))).containsExactly("update practice_feedback");
        assertThat(statementsOf(() -> new TransactionTemplate(transactionManager).execute(tx ->
                erasure.erase(AccountErasureStep.PRACTICE_FEEDBACK, closing(other, now)))))
                .containsExactly("update practice_feedback");
        assertThat(statementsOf(() -> new TransactionTemplate(transactionManager).execute(tx -> {
            groupPart.erase(PracticeGroupErasureStep.PRACTICE_FEEDBACK,
                    new ErasedPracticeGroup(user, practice, List.of(practice), keeper, now));
            return null;
        }))).containsExactly("update practice_feedback");
    }

    // ---- 도움 ----

    private static final Pattern KIND = Pattern.compile("^(?:with \\w+ as \\( ?)?(select|insert|update|delete)\\b.*");
    private static final Pattern TABLE = Pattern.compile("\\b(?:from|join|into|update) (?!set\\b)(\\w+)\\b");

    /**
     * 문장을 "<종류> <문장에 나오는 표(가나다 순)>[ on conflict]" 로 줄인다. 데이터를 바꾸는 CTE 는 안쪽 문장의 종류로 본다. 별칭·열
     * 목록·매개변수 표기는 두 구현이 달라 견주지 않는다.
     */
    static String label(String sql) {
        String text = sql.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        Matcher kind = KIND.matcher(text);
        if (!kind.matches()) {
            return text;
        }
        TreeSet<String> tables = new TreeSet<>();
        Matcher table = TABLE.matcher(text);
        while (table.find()) {
            if (!table.group(1).equals("inserted")) {
                tables.add(table.group(1));
            }
        }
        return kind.group(1) + " " + String.join(" ", tables) + (text.contains(" on conflict") ? " on conflict" : "");
    }

    private List<String> statementsOf(Supplier<?> call) {
        SqlRecorder.STATEMENTS.get().clear();
        call.get();
        List<String> sent = SqlRecorder.STATEMENTS.get().stream().map(FeedbackStoreIT::label).toList();
        SqlRecorder.STATEMENTS.get().clear();
        return sent;
    }

    private static ClosingAccount closing(UUID userId, Instant at) {
        return new ClosingAccount(userId, false, at, LocalDate.ofInstant(at, ZoneOffset.UTC));
    }

    private UUID user(String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,?)", id, status);
        return id;
    }

    private UUID practice(UUID owner) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO practices(id,user_id,root_id,ordinal,stage,experience_version,blockage_kind,sub_branch)
                VALUES (?,?,?,1,'conversing','legacy','표현','감정')
                """, id, owner, id);
        return id;
    }

    private void row(UUID id, UUID userId, UUID practiceId, Instant createdAt, String email, String phone) {
        jdbc.update("""
                INSERT INTO practice_feedback(id,user_id,practice_id,screen,trigger,body,contact_email,contact_phone,
                                              request_id,created_at,updated_at)
                VALUES (?,?,?,'coach','leave','본문',?,?,?,?,?)
                """, id, userId, practiceId, email, phone, UUID.randomUUID(), timestamp(createdAt), timestamp(createdAt));
    }

    private static OffsetDateTime timestamp(Instant value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    private static UUID id(int n) {
        return UUID.fromString("00000000-0000-0000-0000-%012d".formatted(n));
    }

    private Connection probe() throws SQLException {
        Connection probe = DriverManager.getConnection(databaseUrl,
                PostgresContainerSupport.POSTGRES.getUsername(), PostgresContainerSupport.POSTGRES.getPassword());
        probe.setAutoCommit(false);
        return probe;
    }

    private static void lock(Connection probe, UUID id, String strength) throws SQLException {
        try (PreparedStatement statement = probe.prepareStatement("SELECT 1 FROM practice_feedback WHERE id=? " + strength)) {
            statement.setObject(1, id);
            statement.execute();
        }
    }

    private String awaitStatementWaitingOn(String table) throws Exception {
        Instant deadline = Instant.now().plusSeconds(10);
        while (Instant.now().isBefore(deadline)) {
            List<String> waiting = jdbc.queryForList("""
                    SELECT query FROM pg_stat_activity
                    WHERE datname=current_database() AND wait_event_type='Lock'
                      AND query ILIKE ?
                    """, String.class, "%" + table + "%");
            if (!waiting.isEmpty()) {
                return waiting.getFirst().strip();
            }
            Thread.sleep(10);
        }
        throw new AssertionError("뒤의 요청이 앞의 잠금 뒤에서 기다리지 않았다");
    }
}
