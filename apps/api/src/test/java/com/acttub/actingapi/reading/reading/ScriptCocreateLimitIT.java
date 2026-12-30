package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.JwtService;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.MutableClock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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

/**
 * 대본 같이 만들기의 하루 한도(SOMA-1210)를 HTTP·실제 Postgres·결제 판정으로 본다. 무료 한도가 켜진 조립에서 무료 회원은 하루(한국
 * 시간 자정부터) 3개, Pro(서버가 준 Pro 기간)는 20개다. 모델은 {@link ScriptCocreateIT.FakeModel} 이다.
 */
@SpringBootTest(properties = {
        "JWT_SECRET=test-secret",
        "BILLING_APP_ENABLED=true",
        "BILLING_FREE_LIMITS_ENABLED=true"})
@AutoConfigureMockMvc
@Import({MutableClock.Fixture.class, ScriptCocreateIT.FakeModel.class})
class ScriptCocreateLimitIT {
    private static final OffsetDateTime PUBLISHED = OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    JwtService jwt;
    @Autowired
    MutableClock clock;
    @Autowired
    ScriptCocreations cocreations;

    private UUID member;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users,consent_documents RESTART IDENTITY CASCADE");
        for (String type : List.of("terms", "privacy", "ai_analysis", "retention")) {
            jdbc.update("""
                    INSERT INTO consent_documents(id,type,version,title,body,required,published_at)
                    VALUES (?,?,'v1',?,?,?,?)
                    """, UUID.randomUUID(), type, type + " 제목", type + " 본문", !"retention".equals(type), PUBLISHED);
        }
        clock.set(Instant.parse("2026-12-17T08:00:00Z"));
        ScriptCocreateIT.FakeModel.PROMPTS.clear();
        member = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", member);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), member, "g-" + member);
        AccountFixtures.passGate(jdbc, member);
    }

    @Test
    @DisplayName("무료 회원은 3개째까지 201, 4개째는 429 free_sample_script_daily_limit 이고 기록이 늘지 않는다. Pro 가 되면 바로 다음 요청이 "
            + "201 이고, 20개째까지 만든 뒤 21개째는 429 sample_script_daily_limit")
    void freeThreeThenProTwenty() throws Exception {
        assertLimits(3, true);
        assertLimits(3, true);
        assertThat(count()).isZero();
        assertThat(ScriptCocreateIT.FakeModel.PROMPTS).isEmpty();
        String id = null;
        for (int left = 2; left >= 0; left--) {
            MockHttpServletResponse made = create();
            assertThat(made.getStatus()).isEqualTo(201);
            assertDaily(made, left, true);
            assertLimits(left, true);
            id = mapper.readTree(made.getContentAsString()).path("id").stringValue(null);
        }
        assertDaily(find(id), 0, true);
        MockHttpServletResponse limited = create();
        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(detail(limited)).isEqualTo("free_sample_script_daily_limit");
        assertThat(count()).isEqualTo(3);

        Instant now = clock.instant();
        jdbc.update("INSERT INTO billing_pro_grants(id,user_id,starts_at,ends_at,reason) VALUES (?,?,?,?,'test')",
                UUID.randomUUID(), member, java.sql.Timestamp.from(now.minus(1, ChronoUnit.HOURS)),
                java.sql.Timestamp.from(now.plus(30, ChronoUnit.DAYS)));
        assertDaily(find(id), 17, false);
        assertLimits(17, false);
        assertThat(create().getStatus()).isEqualTo(201);

        // 오늘 만든 것을 20개로 채운다(지금 4개).
        for (int i = 0; i < 15; i++) {
            cocreations.start(UUID.randomUUID(), member, UUID.randomUUID(), now.minusSeconds(60), now, 100, 100);
        }
        assertThat(create().getStatus()).isEqualTo(201);
        assertThat(count()).isEqualTo(20);
        assertLimits(0, false);
        MockHttpServletResponse proLimited = create();
        assertThat(proLimited.getStatus()).isEqualTo(429);
        assertThat(detail(proLimited)).isEqualTo("sample_script_daily_limit");
    }

    @Test
    @DisplayName("무료 회원이 한국 시간 자정 직전에 3개를 다 쓰면 그날은 429 이고, 자정이 되면 바로 다시 201 이다")
    void freeLimitResetsAtSeoulMidnight() throws Exception {
        clock.set(Instant.parse("2026-12-17T14:59:00Z")); // 23:59 KST
        for (int i = 0; i < 3; i++) {
            assertThat(create().getStatus()).isEqualTo(201);
        }
        clock.set(Instant.parse("2026-12-17T14:59:59Z"));
        assertThat(create().getStatus()).isEqualTo(429);

        assertLimits(0, true);
        clock.set(Instant.parse("2026-12-17T15:00:00Z")); // 12월 18일 00:00 KST
        assertLimits(3, true);
        assertThat(create().getStatus()).isEqualTo(201);
        assertThat(count()).isEqualTo(4);
    }

    private void assertLimits(int left, boolean freeLimited) throws Exception {
        var response = mvc.perform(get("/v2/sample-scripts/limits")
                        .header("Authorization", "Bearer " + jwt.issueAccessToken(member).value()))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(response.getContentAsString()).propertyNames())
                .containsExactlyInAnyOrder("daily_left", "free_limited");
        assertDaily(response, left, freeLimited);
    }

    private void assertDaily(MockHttpServletResponse response, int left, boolean freeLimited) throws Exception {
        JsonNode body = mapper.readTree(response.getContentAsString());
        assertThat(LenientJson.intValue(body.path("daily_left"))).isEqualTo(left);
        assertThat(body.path("free_limited").booleanValue()).isEqualTo(freeLimited);
    }

    private MockHttpServletResponse find(String id) throws Exception {
        return mvc.perform(get("/v2/sample-scripts/{id}", id)
                        .header("Authorization", "Bearer " + jwt.issueAccessToken(member).value()))
                .andReturn()
                .getResponse();
    }

    private MockHttpServletResponse create() throws Exception {
        return mvc.perform(post("/v2/sample-scripts")
                        .header("Authorization", "Bearer " + jwt.issueAccessToken(member).value())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"request_id":"%s","character_count":1,"length_minutes":1}
                                """.formatted(UUID.randomUUID())))
                .andReturn()
                .getResponse();
    }

    private String detail(MockHttpServletResponse response) throws Exception {
        return LenientJson.asText(mapper.readTree(response.getContentAsString()).path("detail"));
    }

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM script_cocreations WHERE user_id=?", Integer.class, member);
    }
}
