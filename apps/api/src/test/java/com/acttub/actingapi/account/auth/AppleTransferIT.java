package com.acttub.actingapi.account.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.integration.oidc.ProviderUnavailable;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.support.MutableClock;
import com.acttub.actingapi.support.RecordingFailureReporter;
import com.acttub.actingapi.support.StubProviders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 애플 팀 이전(SOMA-1245)의 두 작업을 관리자 경로와 실제 Postgres 로 본다. 애플은 스텁이다
 * ({@link StubProviders.StubAppleMigrations}: 이전용 ID 는 {@code t:<sub>}, 새 sub 는 {@code new:<이전용 ID>}).
 */
@SpringBootTest(properties = {"JWT_SECRET=test-secret", "ADMIN_OPS_TOKEN=admin-secret"})
@AutoConfigureMockMvc
@Import({StubProviders.class, MutableClock.Fixture.class, RecordingFailureReporter.Fixture.class})
class AppleTransferIT {
    private static final String ISSUE = "/v2/admin/apple-transfer/transfer-subs";
    private static final String EXCHANGE = "/v2/admin/apple-transfer/new-subs";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired StubProviders.StubAppleMigrations apple;
    @Autowired RecordingFailureReporter failures;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        apple.reset();
        failures.clear();
        // 행 id 순서가 커서 순서다.
        identity(1, "apple", "s1");
        identity(2, "apple", "s2");
        identity(3, "apple", "s3");
        identity(4, "google", "g4");
        // 탈퇴한 애플 신원 — 제공자 ID 가 비고 해시만 남았다. 대상이 아니다.
        UUID gone = user(5);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid,uid_hash) VALUES (?,?,'apple',NULL,'k1:gone')",
                id(5), gone);
    }

    @Test
    @DisplayName("dry_run 은 탈퇴하지 않은 애플 신원 수만 세고 애플을 부르지 않는다")
    void dryRunOnlyCounts() throws Exception {
        JsonNode issue = run(ISSUE, true, null, null);
        assertThat(issue.path("dry_run").asBoolean()).isTrue();
        assertThat(issue.path("targets").asLong()).isEqualTo(3);
        assertThat(issue.path("processed").asInt()).isZero();
        assertThat(apple.asked).isEmpty();
        assertThat(column("apple_transfer_sub")).containsOnlyNulls();

        assertThat(run(EXCHANGE, true, null, null).path("targets").asLong()).as("아직 이전용 ID 가 없다").isZero();
    }

    @Test
    @DisplayName("이전용 ID 받기: 저장하고, 다시 불러도 받은 행은 건너뛰고, 거절·무응답은 사유별로 세고 남긴다")
    void issueStoresTransferSubsAndIsSafeToRepeat() throws Exception {
        apple.rejected.add("s2");
        apple.down.add("s3");

        JsonNode first = run(ISSUE, false, null, null);

        assertThat(first.path("targets").asLong()).isEqualTo(3);
        assertThat(first.path("processed").asInt()).isEqualTo(3);
        assertThat(first.path("succeeded").asInt()).isEqualTo(1);
        assertThat(mapper.convertValue(first.path("failures"), Map.class))
                .isEqualTo(Map.of("invalid_request", 1, "apple_unavailable", 1));
        assertThat(first.path("next_after").isNull()).isTrue();
        assertThat(transferSubOf("s1")).isEqualTo("t:s1");
        assertThat(first.toString()).as("사람을 가리키는 값은 싣지 않는다").doesNotContain("s1", "t:");
        // 애플의 무응답만 External Failure 로 보고하고, 사용자별 거절은 세기만 한다(ADR-025).
        assertThat(failures.reports()).singleElement().satisfies(report -> {
            assertThat(report.context()).isEqualTo("AppleTransferService.transfer_sub");
            assertThat(report.kind()).isEqualTo(FailureKind.EXTERNAL);
            assertThat(report.failure()).isInstanceOf(ProviderUnavailable.class);
        });

        apple.rejected.clear();
        apple.down.clear();
        apple.asked.clear();
        JsonNode second = run(ISSUE, false, null, null);
        assertThat(second.path("targets").asLong()).as("남은 두 행만 대상이다").isEqualTo(2);
        assertThat(second.path("succeeded").asInt()).isEqualTo(2);
        assertThat(apple.asked).containsExactly("s2", "s3");

        assertThat(run(ISSUE, false, null, null).path("targets").asLong()).isZero();
        assertThat(column("apple_transfer_sub")).containsExactlyInAnyOrder("t:s1", "t:s2", "t:s3", null, null);
    }

    @Test
    @DisplayName("받은 이전용 ID 가 이미 다른 신원에 있으면 덮지 않고 conflicts 로 센다")
    void issueCountsATransferSubAlreadyHeldByAnotherIdentity() throws Exception {
        // 이미 옮긴 신원이 같은 이전용 ID 를 갖고 있다. 이 행은 두 작업 어느 쪽의 대상도 아니다.
        identity(6, "apple", "moved-new-sub");
        jdbc.update("UPDATE user_identities SET apple_transfer_sub='t:s1', apple_transferred_at=now() WHERE id = ?", id(6));

        JsonNode run = run(ISSUE, false, null, null);

        assertThat(run.path("conflicts").asInt()).isEqualTo(1);
        assertThat(run.path("succeeded").asInt()).isEqualTo(2);
        assertThat(transferSubOf("s1")).isNull();
        assertThat(transferSubOf("moved-new-sub")).isEqualTo("t:s1");
    }

    @Test
    @DisplayName("limit 만큼 하고 next_after 로 다음 묶음을 잇는다")
    void batchesFollowTheCursor() throws Exception {
        JsonNode first = run(ISSUE, false, 2, null);
        assertThat(first.path("processed").asInt()).isEqualTo(2);
        assertThat(first.path("next_after").asString()).isEqualTo(id(2).toString());

        JsonNode second = run(ISSUE, false, 2, first.path("next_after").asString());
        assertThat(second.path("targets").asLong()).isEqualTo(1);
        assertThat(second.path("processed").asInt()).isEqualTo(1);
        assertThat(second.path("next_after").isNull()).isTrue();
        assertThat(apple.asked).containsExactly("s1", "s2", "s3");
    }

    @Test
    @DisplayName("새 ID 로 바꾸기: 제공자 ID 를 갈아 끼우고, 다시 불러도 안전하고, 새 sub 가 다른 신원에 있으면 덮지 않는다")
    void exchangeReplacesProviderUidsAndReportsConflicts() throws Exception {
        run(ISSUE, false, null, null);
        // s3 의 새 sub 가 이미 다른 애플 신원에 붙어 있다(이전 뒤 따로 가입한 경우).
        identity(6, "apple", "taken-new-sub");
        apple.newSubs.put("t:s3", "taken-new-sub");
        apple.asked.clear();

        JsonNode first = run(EXCHANGE, false, null, null);

        assertThat(first.path("targets").asLong()).isEqualTo(3);
        assertThat(first.path("succeeded").asInt()).isEqualTo(2);
        assertThat(first.path("conflicts").asInt()).isEqualTo(1);
        assertThat(uidOf(1)).isEqualTo("new:t:s1");
        assertThat(uidOf(2)).isEqualTo("new:t:s2");
        assertThat(uidOf(3)).as("충돌은 덮어쓰지 않는다").isEqualTo("s3");
        assertThat(uidOf(6)).isEqualTo("taken-new-sub");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM user_identities WHERE apple_transferred_at IS NOT NULL", Integer.class)).isEqualTo(2);

        apple.asked.clear();
        JsonNode second = run(EXCHANGE, false, null, null);
        assertThat(second.path("targets").asLong()).as("바뀐 행은 빠지고 충돌한 행만 남는다").isEqualTo(1);
        assertThat(second.path("conflicts").asInt()).isEqualTo(1);
        assertThat(apple.asked).containsExactly("t:s3");
        assertThat(uidOf(1)).isEqualTo("new:t:s1");
    }

    @Test
    @DisplayName("키 설정이 없거나 애플이 자격을 거절하면 503 이고, 토큰이 틀리면 401 이다")
    void misconfigurationAndAuth() throws Exception {
        apple.misconfigured = true;
        MockHttpServletResponse stopped = perform(ISSUE, "{\"dry_run\":false}", "Bearer admin-secret");
        assertThat(stopped.getStatus()).isEqualTo(503);
        assertThat(mapper.readTree(stopped.getContentAsString()))
                .isEqualTo(mapper.readTree("{\"detail\":\"provider_not_configured\"}"));
        assertThat(column("apple_transfer_sub")).containsOnlyNulls();
        assertThat(failures.reports()).as("설정 오류는 503 을 내는 자리(ApiErrorAdvice)가 Unexpected 로 보고한다")
                .noneMatch(report -> report.kind() == FailureKind.EXTERNAL);

        MockHttpServletResponse unauthorized = perform(ISSUE, "{\"dry_run\":true}", "Bearer wrong");
        assertThat(unauthorized.getStatus()).isEqualTo(401);
        assertThat(perform(EXCHANGE, "{\"dry_run\":true}", "").getStatus()).isEqualTo(401);
        assertThat(perform(ISSUE, "{\"limit\":10}", "Bearer admin-secret").getStatus())
                .as("dry_run 은 빠뜨릴 수 없다").isEqualTo(422);
        assertThat(perform(ISSUE, "{\"dry_run\":true,\"limit\":201}", "Bearer admin-secret").getStatus())
                .isEqualTo(422);
    }

    // ---- helpers ----

    private JsonNode run(String path, boolean dryRun, Integer limit, String after) throws Exception {
        StringBuilder body = new StringBuilder("{\"dry_run\":").append(dryRun);
        if (limit != null) {
            body.append(",\"limit\":").append(limit);
        }
        if (after != null) {
            body.append(",\"after\":\"").append(after).append('"');
        }
        MockHttpServletResponse response = perform(path, body.append('}').toString(), "Bearer admin-secret");
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("private, no-store");
        return mapper.readTree(response.getContentAsString());
    }

    private MockHttpServletResponse perform(String path, String body, String authorization) throws Exception {
        return mvc.perform(post(path)
                        .header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse();
    }

    private void identity(int n, String provider, String uid) {
        UUID user = user(n);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,?,?)",
                id(n), user, provider, uid);
    }

    private UUID user(int n) {
        UUID user = UUID.fromString(String.format("10000000-0000-4000-8000-%012d", n));
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", user);
        return user;
    }

    private static UUID id(int n) {
        return UUID.fromString(String.format("00000000-0000-4000-8000-%012d", n));
    }

    private String uidOf(int n) {
        return jdbc.queryForObject("SELECT provider_uid FROM user_identities WHERE id = ?", String.class, id(n));
    }

    private String transferSubOf(String uid) {
        return jdbc.queryForObject(
                "SELECT apple_transfer_sub FROM user_identities WHERE provider_uid = ?", String.class, uid);
    }

    private List<String> column(String name) {
        return jdbc.queryForList("SELECT " + name + " FROM user_identities", String.class);
    }
}
