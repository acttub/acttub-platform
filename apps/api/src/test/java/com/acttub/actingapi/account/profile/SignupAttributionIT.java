package com.acttub.actingapi.account.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.account.profile.app.ProfileService;
import com.acttub.actingapi.support.AccountFixtures;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * 가입 계정의 유입 광고(SOMA-588) — {@code PUT /v2/me/signup-attribution} 을 HTTP 와 실제 Postgres 로 본다.
 * 처음 온 값만 남는지, 값 규칙이 422 로 막히는지, 탈퇴가 기록을 지우는지.
 */
@SpringBootTest(properties = {
    "JWT_SECRET=test-secret",
    "ADMIN_OPS_TOKEN=admin-secret",
    "ADMIN_OPS_EXCLUDE_EMAILS=team@acttub.com"})
@AutoConfigureMockMvc
class SignupAttributionIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtService jwt;

    @Autowired
    ProfileService profiles;

    @Autowired
    ObjectMapper mapper;

    private UUID member;
    private String bearer;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users,consent_documents RESTART IDENTITY CASCADE");
        OffsetDateTime publishedAt = OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO consent_documents(id,type,version,title,body,required,published_at)
                VALUES (?,'terms','v1','약관','본문',true,?)
                """, UUID.randomUUID(), publishedAt);
        jdbc.update("""
                INSERT INTO consent_documents(id,type,version,title,body,required,published_at)
                VALUES (?,'privacy','v1','개인정보 수집·이용','본문',true,?)
                """, UUID.randomUUID(), publishedAt);
        member = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", member);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), member, "g-" + member);
        AccountFixtures.passGate(jdbc, member);
        bearer = "Bearer " + jwt.issueAccessToken(member).value();
    }

    @Test
    @DisplayName("처음 온 유입 광고만 남는다 — 다시 보내도 204 이고 첫 값이 그대로다")
    void firstAttributionWinsAndRetriesAreHarmless() throws Exception {
        assertThat(record("""
                {"source":"airbridge","platform":"ios","channel":"facebook.business",
                 "campaign":"ACTTUB | iOS 앱 설치 릴스","ad_group":"iOS 앱 설치 | 연기",
                 "ad_creative":"대사분석 릴스 | iOS 앱 설치","content":null,"term":null,"sub_publisher":null}
                """).getStatus()).isEqualTo(204);
        assertThat(record("""
                {"source":"airbridge","platform":"android","channel":"unattributed"}
                """).getStatus()).isEqualTo(204);

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT platform,channel,campaign,ad_group,ad_creative,content,recorded_via FROM user_signup_attributions WHERE user_id=?",
                member);
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst())
                .containsEntry("platform", "ios")
                .containsEntry("channel", "facebook.business")
                .containsEntry("campaign", "ACTTUB | iOS 앱 설치 릴스")
                .containsEntry("ad_group", "iOS 앱 설치 | 연기")
                .containsEntry("ad_creative", "대사분석 릴스 | iOS 앱 설치")
                .containsEntry("content", null)
                .containsEntry("recorded_via", "app");
    }

    @Test
    @DisplayName("앞뒤 공백은 걷고, 빈 선택 값은 NULL 로 적는다")
    void blankOptionalValuesAreStoredAsNull() throws Exception {
        assertThat(record("""
                {"source":"airbridge","platform":"android","channel":"  unattributed  ","campaign":"   "}
                """).getStatus()).isEqualTo(204);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT channel,campaign FROM user_signup_attributions WHERE user_id=?", member);
        assertThat(row).containsEntry("channel", "unattributed").containsEntry("campaign", null);
    }

    @Test
    @DisplayName("게스트는 유입 광고를 적을 수 없다")
    void guestsAreRefused() throws Exception {
        UUID guest = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", guest);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'guest',?)",
                UUID.randomUUID(), guest, "guest-" + guest);
        bearer = "Bearer " + jwt.issueAccessToken(guest).value();

        MockHttpServletResponse response = record("""
                {"source":"airbridge","platform":"ios","channel":"unattributed"}
                """);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(LenientJson.asText(mapper.readTree(response.getContentAsString()).path("detail")))
                .isEqualTo("member_only");
        assertThat(count(guest)).isZero();
    }

    @Test
    @DisplayName("값 규칙을 어기면 422 이고 아무것도 적지 않는다")
    void invalidValuesAreRejected() throws Exception {
        assertThat(record("""
                {"source":"airbridge","platform":"web","channel":"facebook.business"}
                """).getStatus()).isEqualTo(422);
        assertThat(record("""
                {"source":"airbridge","platform":"ios","channel":"   "}
                """).getStatus()).isEqualTo(422);
        assertThat(record("""
                {"source":"appsflyer","platform":"ios","channel":"facebook.business"}
                """).getStatus()).isEqualTo(422);
        assertThat(record("""
                {"source":"airbridge","platform":"ios","channel":"facebook.business","campaign":"%s"}
                """.formatted("가".repeat(201))).getStatus()).isEqualTo(422);
        assertThat(record("""
                {"source":"airbridge","platform":"ios","channel":"facebook.business","idfa":"x"}
                """).getStatus()).as("광고 식별자 같은 모르는 키는 받지 않는다").isEqualTo(422);

        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("DB도 source/platform 조합과 웹 안전 문자열을 거절한다")
    void databaseRejectsInvalidCombinationsAndUnsafeWebValues() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO user_signup_attributions(user_id,source,platform,channel)
                VALUES (?,'web_utm','ios','instagram')
                """, member)).hasMessageContaining("ck_user_signup_attributions_source_platform");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO user_signup_attributions(user_id,source,platform,channel)
                VALUES (?,'airbridge','web','unattributed')
                """, member)).hasMessageContaining("ck_user_signup_attributions_source_platform");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO user_signup_attributions(user_id,source,platform,channel)
                VALUES (?,'web_utm','web','https://example.com')
                """, member)).hasMessageContaining("ck_user_signup_attributions_web_values");
        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("탈퇴하면 유입 기록을 행째 지우고, 탈퇴한 계정에는 다시 적지 않는다")
    void withdrawalErasesTheAttribution() throws Exception {
        assertThat(record("""
                {"source":"airbridge","platform":"ios","channel":"facebook.business"}
                """).getStatus()).isEqualTo(204);

        profiles.withdraw(member);

        assertThat(count()).isZero();
        assertThat(record("""
                {"source":"airbridge","platform":"ios","channel":"facebook.business"}
                """).getStatus()).isEqualTo(403);
        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("ops-core 는 가명과 광고 이름만 싣고 팀 계정은 뺀다")
    void opsCoreListsAttributionsByPseudonymWithoutTheTeam() throws Exception {
        assertThat(record("""
                {"source":"airbridge","platform":"ios","channel":"facebook.business",
                 "campaign":"ACTTUB | iOS 앱 설치 릴스","ad_group":"iOS 앱 설치 | 연기","ad_creative":"대사분석 릴스"}
                """).getStatus()).isEqualTo(204);
        UUID team = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,email,status) VALUES (?,'team@acttub.com','active')", team);
        jdbc.update("""
                INSERT INTO user_signup_attributions(user_id,source,platform,channel)
                VALUES (?,'airbridge','android','unattributed')
                """, team);

        var response = mvc.perform(get("/v2/admin/ops-core").header("Authorization", "Bearer admin-secret"))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode rows = mapper.readTree(response.getContentAsString()).path("signup_attributions");

        assertThat(rows.isArray()).isTrue();
        assertThat(rows).hasSize(1);
        JsonNode row = rows.get(0);
        assertThat(row.propertyNames().iterator()).toIterable().containsExactly(
                "actor", "signup_at", "source", "platform", "channel", "medium", "campaign", "ad_group", "ad_creative", "recorded_via");
        assertThat(LenientJson.asText(row.path("actor"))).isEqualTo("배우 " + md5(member.toString()).substring(0, 8));
        assertThat(LenientJson.asText(row.path("source"))).isEqualTo("airbridge");
        assertThat(LenientJson.asText(row.path("platform"))).isEqualTo("ios");
        assertThat(row.path("medium").isNull()).isTrue();
        assertThat(LenientJson.asText(row.path("campaign"))).isEqualTo("ACTTUB | iOS 앱 설치 릴스");
        assertThat(LenientJson.asText(row.path("signup_at"))).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:00:00\\.000000Z");
    }

    private static String md5(String value) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("MD5").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private MockHttpServletResponse record(String body) throws Exception {
        return mvc.perform(put("/v2/me/signup-attribution")
                        .header("Authorization", bearer)
                        .header("X-Acttub-Client", "app/0.1.2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse();
    }

    private int count() {
        return count(member);
    }

    private int count(UUID userId) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM user_signup_attributions WHERE user_id=?", Integer.class, userId);
        return count == null ? 0 : count;
    }
}
