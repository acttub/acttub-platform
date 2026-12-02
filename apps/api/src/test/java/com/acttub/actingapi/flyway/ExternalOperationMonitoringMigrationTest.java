package com.acttub.actingapi.flyway;

import static com.acttub.actingapi.flyway.FlywaySupport.applyRawBaseline;
import static com.acttub.actingapi.flyway.FlywaySupport.committedCount;
import static com.acttub.actingapi.flyway.FlywaySupport.connect;
import static com.acttub.actingapi.flyway.FlywaySupport.dataSource;
import static com.acttub.actingapi.flyway.FlywaySupport.flywayFor;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.adapter.db.CoachStorageFixtures;
import com.acttub.actingapi.support.PostgresContainerSupport;
import com.acttub.actingapi.support.SchemaFingerprint;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;

class ExternalOperationMonitoringMigrationTest {

    /** 옛 연습 흐름의 표를 지우기(V110) 직전 판. */
    private static final String BEFORE_DROP = "109";

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deployedThreeLayerV5AcceptsMonitoringWithoutChangingHistoryOrExistingRows(boolean baselined)
            throws Exception {
        String url = PostgresContainerSupport.createDatabase("monitoring_after_three_layers");
        if (baselined) {
            applyRawBaseline(url);
            flywayFor(url).baseline();
        }
        Flyway.configure().dataSource(dataSource(url)).locations("classpath:db/migration")
                .target("5").load().migrate();
        var jdbc = new JdbcTemplate(dataSource(url));
        List<String> history = jdbc.queryForList(
                "SELECT version || '|' || type || '|' || coalesce(checksum::text, 'null') "
                        + "FROM flyway_schema_history ORDER BY installed_rank", String.class);
        assertThat(jdbc.queryForObject(
                "SELECT script FROM flyway_schema_history WHERE version='5'", String.class))
                .isEqualTo("V5__three_layer_coaching.sql");

        var fixtures = new CoachStorageFixtures(jdbc);
        UUID user = fixtures.insertUser();
        var practice = fixtures.insertPractice(user);
        UUID summary = fixtures.insertSummary(practice.id());
        UUID coach = UUID.randomUUID();
        var now = CoachStorageFixtures.NOW.atOffset(ZoneOffset.UTC);
        fixtures.insertCoachSession(coach, practice.id(), summary, "closed", now, List.of());
        // V5 에는 넘김의 갈래·원문 칸이 NOT NULL 로 있다(V99 가 지운다). 공용 픽스처는 지금 스키마를 따르므로 직접 심는다.
        UUID handoff = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO coaching_handoffs(id,coach_session_id,practice_session_id,branch_kind,handoff_json,created_at)
                VALUES (?,?,?,'coaching','{}'::jsonb,?)
                """, handoff, coach, practice.id(), now);
        UUID operation = fixtures.insertRunningCoachStartOperation(user, practice.id(), UUID.randomUUID());
        jdbc.update("UPDATE practice_sessions SET experience_version='three_layers_v1' WHERE id=?", practice.id());
        jdbc.update("""
                UPDATE coach_sessions SET coaching_state_json='{"revision":2}',
                    state_revision=2, close_reason='actor_finished' WHERE id=?
                """, coach);
        jdbc.update("UPDATE coaching_handoffs SET state_revision=2 WHERE id=?", handoff);
        jdbc.update("INSERT INTO practice_reports (practice_session_id, source_handoff_id, report_type, report_json) "
                + "VALUES (?, ?, 'practice_note', '{\"report_type\":\"practice_note\",\"mode\":\"record_only\"}')",
                practice.id(), handoff);
        jdbc.update("UPDATE external_operations SET status='failed', error_code='historical_failure', "
                + "lease_token=NULL, lease_expires_at=NULL WHERE id=?", operation);
        List<String> tables = List.of("practice_sessions", "coach_sessions", "coaching_handoffs",
                "practice_reports", "external_operations");
        List<String> before = tables.stream().map(table -> originalRow(jdbc, table)).toList();

        // 옛 연습 흐름의 표는 V110 이 지운다. 그 앞까지 올려 옛 행이 그대로인지 본다.
        var result = Flyway.configure().configuration(flywayFor(url).getConfiguration()).target(BEFORE_DROP).load().migrate();

        assertThat(result.migrationsExecuted).isEqualTo(Integer.parseInt(BEFORE_DROP) - 5);
        assertThat(result.migrations.getFirst().version).isEqualTo("6");
        assertThat(jdbc.queryForList(
                "SELECT version || '|' || type || '|' || coalesce(checksum::text, 'null') "
                        + "FROM flyway_schema_history WHERE version::int <= 5 ORDER BY installed_rank", String.class))
                .containsExactlyElementsOf(history);
        assertThat(tables.stream().map(table -> originalRow(jdbc, table)).toList()).containsExactlyElementsOf(before);
        // 운영이 2026-11-27 에 한 옛 연습 옮기기의 모양 — 회차와 가장 최근 대화가 같은 id 로 새 표에 있다. V110 은 이것이 없으면
        // 지우지 않고 멈춘다.
        jdbc.update("""
                INSERT INTO practices(id,user_id,root_id,ordinal,stage,close_reason,experience_version,situation,
                                      character_context,goal,blockage_kind,sub_branch,created_at,updated_at)
                SELECT id,user_id,id,1,'closed','conversation_closed',experience_version,situation,character_context,goal,
                       blockage_kind,sub_branch,created_at,updated_at
                FROM practice_sessions
                """);
        jdbc.update("""
                INSERT INTO coach_conversations(id,practice_id,start_request_id,status,close_reason,created_at,updated_at)
                SELECT id,practice_session_id,id,status,'user_ended',created_at,updated_at FROM coach_sessions
                """);
        assertThat(flywayFor(url).migrate().migrationsExecuted).isEqualTo(committedCount() - Integer.parseInt(BEFORE_DROP));
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM external_operations WHERE id=?
                    AND last_failure_classification IS NULL AND waiting_since IS NULL
                    AND execution_started_at IS NULL AND monitoring_updated_at IS NULL
                    AND monitoring_lease_token IS NULL
                """, Long.class, operation)).isEqualTo(1);
        try (var connection = connect(url)) {
            assertThat(SchemaFingerprint.of(connection)).containsExactlyElementsOf(SchemaFingerprint.expected());
        }
        assertThat(flywayFor(url).migrate().migrationsExecuted).isZero();
    }

    private static String originalRow(JdbcTemplate jdbc, String table) {
        // 뒤 마이그레이션이 더한 칸과, V96·V99 가 지운 옛 칸(SOMA-1142)은 견주지 않는다.
        return jdbc.queryForObject("SELECT (to_jsonb(stored) - ARRAY['last_failure_classification', 'waiting_since', "
                + "'execution_started_at', 'monitoring_updated_at', 'monitoring_lease_token', 'subtext', "
                + "'branch_kind', 'handoff_json', 'conversation_summary'])::text FROM "
                + table + " stored", String.class);
    }
}
