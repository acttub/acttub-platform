package com.acttub.actingapi.content.ads;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.support.AccountFixtures;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 광고가 보는 Pro 가 결제 화면이 보여 주는 Pro 와 같은지 HTTP 와 실제 Postgres 로 본다. 구독·Pro 기간의 상태마다
 * {@code GET /v2/billing/me} 의 {@code pro} 와 {@code GET /v2/ads} 의 결과(Pro 는 NONE)를 나란히 읽는다. 광고의 Pro 판정이
 * 결제의 구현에 닿지 않으면(조립이 빠져 모두 무료로 보면) Pro 회원에게 광고가 나가고 이 테스트가 실패한다.
 */
@SpringBootTest(properties = {
        "JWT_SECRET=test-secret",
        "BILLING_WEB_ENABLED=true",
        "BILLING_WEB_RETURN_URL=https://acttub.com/pricing/result",
        "BILLING_PUBLIC_ORIGIN=https://billing.acttub.test",
        "BILLING_TOSS_CLIENT_KEY=test_ck_fakefakefake1234",
        "BILLING_TOSS_SECRET_KEY=test_sk_fakefakefake1234",
        "BILLING_RENEWAL_POLL_MS=3600000",
        "BILLING_RENEWAL_INITIAL_DELAY_MS=3600000"})
@AutoConfigureMockMvc
class AdProParityIT {

    /** 구독 행. status 가 null 이면 구독이 없다. */
    private record Subscription(String status, String provider, Duration periodEndFromNow) {
        static final Subscription NONE = new Subscription(null, null, null);
    }

    /** 한 사람의 상태와 기대하는 Pro. grantEndFromNow 가 null 이면 받은 Pro 기간이 없다. */
    private record Case(String name, Subscription subscription, Duration grantEndFromNow, boolean pro) {
    }

    private static final Duration AHEAD = Duration.ofDays(10);
    private static final Duration PAST = Duration.ofDays(-10);

    private static final List<Case> CASES = List.of(
            new Case("구독도 Pro 기간도 없음", Subscription.NONE, null, false),
            new Case("토스 active, 기간 남음", new Subscription("active", "toss", AHEAD), null, true),
            new Case("토스 active, 기간 지남(자동결제가 늦음)", new Subscription("active", "toss", PAST), null, true),
            new Case("토스 canceled, 기간 남음", new Subscription("canceled", "toss", AHEAD), null, true),
            new Case("토스 canceled, 기간 지남", new Subscription("canceled", "toss", PAST), null, false),
            new Case("토스 past_due(다시 결제를 시도하는 동안)", new Subscription("past_due", "toss", PAST), null, true),
            new Case("애플 past_due", new Subscription("past_due", "apple", PAST), null, false),
            new Case("토스 expired", new Subscription("expired", "toss", PAST), null, false),
            new Case("애플 active, 기간이 1시간 지남(갱신 알림 여유 안)", new Subscription("active", "apple", Duration.ofHours(-1)), null, true),
            new Case("애플 active, 기간이 7시간 지남(여유 밖)", new Subscription("active", "apple", Duration.ofHours(-7)), null, false),
            new Case("구글 canceled, 기간 남음", new Subscription("canceled", "google", AHEAD), null, true),
            new Case("구글 canceled, 기간 지남", new Subscription("canceled", "google", Duration.ofHours(-1)), null, false),
            new Case("받은 Pro 기간만 있음", Subscription.NONE, AHEAD, true),
            new Case("받은 Pro 기간이 끝남", Subscription.NONE, PAST, false),
            new Case("토스 expired 인데 받은 Pro 기간이 남음", new Subscription("expired", "toss", PAST), AHEAD, true));

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    UUID user;
    String bearer;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users,consent_documents,ads RESTART IDENTITY CASCADE");
        for (String type : List.of("terms", "privacy", "ai_analysis", "retention")) {
            jdbc.update("""
                    INSERT INTO consent_documents(id,type,version,locale,title,body,required,published_at)
                    VALUES (?,?,'v1','ko',?,?,?,?)
                    """, UUID.randomUUID(), type, type, type, !"retention".equals(type),
                    OffsetDateTime.of(2026, 9, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        }
        // 빈도 상한에 걸리지 않게 넉넉히 둔다. 이 테스트는 상태마다 광고를 한 번씩 고른다.
        jdbc.update("UPDATE ad_settings SET window_minutes=10,window_cap=100,first_day_cap=100");
        user = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status,email) VALUES (?,'active','actor@example.com')", user);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), user, "g-" + user);
        AccountFixtures.passGate(jdbc, user);
        bearer = "Bearer " + jwt.issueAccessToken(user).value();
        finishReading();
    }

    @Test
    @DisplayName("구독·Pro 기간의 상태마다 광고가 보는 Pro 는 결제 화면의 pro 와 같다 — Pro 는 광고 NONE, 무료는 NETWORK")
    void adsSeeTheSameProAsBilling() throws Exception {
        SoftAssertions soft = new SoftAssertions();
        for (Case state : CASES) {
            seed(state);
            soft.assertThat(json("/v2/billing/me").path("pro").asBoolean())
                    .as("%s: 결제 화면의 pro", state.name()).isEqualTo(state.pro());
            soft.assertThat(LenientJson.asText(json("/v2/ads?slot=settings_top").path("kind")))
                    .as("%s: 광고", state.name()).isEqualTo(state.pro() ? "NONE" : "NETWORK");
        }
        soft.assertAll();
    }

    private void seed(Case state) {
        jdbc.update("DELETE FROM billing_subscriptions WHERE user_id=?", user);
        jdbc.update("DELETE FROM billing_pro_grants WHERE user_id=?", user);
        Instant now = Instant.now();
        Subscription sub = state.subscription();
        if (sub.status() != null) {
            UUID id = UUID.randomUUID();
            Instant end = now.plus(sub.periodEndFromNow());
            boolean store = !"toss".equals(sub.provider());
            jdbc.update("""
                    INSERT INTO billing_subscriptions(id,user_id,status,provider,store_product_id,customer_key,amount,
                        current_period_start,current_period_end,created_at)
                    VALUES (?,?,?,?,?,?,3900,?,?,?)
                    """, id, user, sub.status(), sub.provider(), store ? "acttub_pro_monthly" : null, "ck-" + id,
                    ts(end.minus(Duration.ofDays(30))), ts(end), ts(end.minus(Duration.ofDays(30))));
        }
        if (state.grantEndFromNow() != null) {
            Instant end = now.plus(state.grantEndFromNow());
            jdbc.update("INSERT INTO billing_pro_grants(id,user_id,starts_at,ends_at,reason) VALUES (?,?,?,?,'시험')",
                    UUID.randomUUID(), user, ts(end.minus(Duration.ofDays(30))), ts(end));
        }
    }

    private static OffsetDateTime ts(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /** 첫 연습(리딩 완료)을 심는다. 첫 연습 전에는 누구에게도 광고가 나가지 않는다. */
    private void finishReading() {
        UUID script = UUID.randomUUID();
        UUID role = UUID.randomUUID();
        UUID line = UUID.randomUUID();
        jdbc.update("INSERT INTO scripts(id,user_id,title,raw_text,raw_hash,source,request_id,request_fingerprint) VALUES (?,?,'갈매기','원문',repeat('0',64),'paste',?,?)",
                script, user, UUID.randomUUID(), "a".repeat(64));
        jdbc.update("INSERT INTO script_characters(id,script_id,name,sort_order) VALUES (?,?,'니나',0)", role, script);
        jdbc.update("INSERT INTO script_lines(id,script_id,ordinal,kind,character_id,text) VALUES (?,?,1,'dialogue',?,'안녕')", line, script, role);
        jdbc.update("""
                INSERT INTO reading_sessions(id,script_id,user_id,request_id,my_character_ids,mode,start_line_id,end_line_id,advance,record,
                                             status,current_line_id)
                VALUES (?,?,?,?,CAST(? AS uuid[]),'read',?,?,'manual',true,'completed',?)
                """, UUID.randomUUID(), script, user, UUID.randomUUID(), "{" + role + "}", line, line, line);
    }

    private JsonNode json(String path) throws Exception {
        MockHttpServletResponse response = mvc.perform(get(path).header("Authorization", bearer)).andReturn().getResponse();
        String body = response.getContentAsString();
        if (response.getStatus() != 200) {
            throw new AssertionError(path + " " + response.getStatus() + " " + body);
        }
        return mapper.readTree(body);
    }
}
