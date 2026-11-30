package com.acttub.actingapi.feature.ads;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.feature.auth.app.JwtService;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.acttub.actingapi.platform.json.LenientJson;

/** app.ads 를 HTTP 와 실제 Postgres 로 본다 — 첫 연습 판정, 고르는 순서, 노출 하루 한 번·클릭 기록, 404·422. */
@SpringBootTest(properties = {"JWT_SECRET=test-secret", "ADS_PRACTICE_SLOT_PERCENT=0"})
@AutoConfigureMockMvc
class AdEndpointIT {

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
        // 빈도 상한(V78)에 걸리지 않게 넉넉히 둔다 — 이 테스트는 고르는 순서를 본다. 상한의 문장은 AdStoreIT, 판정은 AdServiceTest 가 본다.
        jdbc.update("UPDATE ad_settings SET window_minutes=10,window_cap=100,first_day_cap=100");
        user = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", user);
        AccountFixtures.passGate(jdbc, user);
        bearer = "Bearer " + jwt.issueAccessToken(user).value();
    }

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

    // 우리 앱 광고 노출 비율은 100% 로 고정한다 — 이 테스트는 고르는 순서만 본다(비율 확률은 AdPickerTest).
    private UUID insertAd(String kind, String slots, String audience, String banner, String path) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ads(id,kind,slots,audience,advertiser_name,headline,image_banner,link_url,app_path,share_percent)
                VALUES (?,?,CAST(? AS text[]),?,'한빛연기학원','문구',?,'https://example.com',?,100)
                """, id, kind, slots, audience, banner, path);
        return id;
    }

    private JsonNode json(MockHttpServletRequestBuilder request, int status) throws Exception {
        var response = mvc.perform(request.header("Authorization", bearer)).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        String body = response.getContentAsString();
        return body.isEmpty() ? null : mapper.readTree(body);
    }

    @Test
    @DisplayName("첫 연습 전엔 NONE, 리딩을 끝내면 직접 → 자체 → NETWORK 순, 연습 중 칸은 비율 0% 라 NONE")
    void pickOrder() throws Exception {
        UUID direct = insertAd("direct", "{home_top}", "all", "https://cdn/banner.png", null);
        insertAd("house", "{home_top,profile_top}", "free", null, "/pro");
        assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "home_top"), 200).path("kind"))).isEqualTo("NONE");

        finishReading();
        JsonNode home = json(get("/v2/ads").param("slot", "home_top"), 200);
        assertThat(LenientJson.asText(home.path("kind"))).isEqualTo("DIRECT");
        assertThat(LenientJson.asText(home.path("size"))).isEqualTo("BANNER");
        assertThat(LenientJson.asInt(home.path("width"))).isEqualTo(320);
        assertThat(LenientJson.asInt(home.path("height"))).isEqualTo(50);
        assertThat(LenientJson.asText(home.path("ad").path("id"))).isEqualTo(direct.toString());
        assertThat(LenientJson.asText(home.path("ad").path("image_url"))).isEqualTo("https://cdn/banner.png");
        assertThat(LenientJson.asText(home.path("ad").path("link_url"))).isEqualTo("https://example.com");

        JsonNode profile = json(get("/v2/ads").param("slot", "profile_top"), 200);
        assertThat(LenientJson.asText(profile.path("kind"))).isEqualTo("HOUSE");
        assertThat(LenientJson.asText(profile.path("ad").path("app_path"))).isEqualTo("/pro");
        assertThat(profile.path("ad").path("link_url").isNull()).isTrue();

        assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "settings_top"), 200).path("kind"))).isEqualTo("NETWORK");
        assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "analyzing_wait"), 200).path("kind"))).isEqualTo("NONE");

        jdbc.update("UPDATE ads SET status='paused' WHERE id=?", direct);
        assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "home_top"), 200).path("kind"))).isEqualTo("HOUSE");
    }

    @Test
    @DisplayName("ad_slot_switches 에서 끈 칸은 광고가 있어도 NONE, 다시 켜면 돌아온다 — 다른 칸은 그대로")
    void slotSwitch() throws Exception {
        insertAd("direct", "{settings_top}", "all", "https://cdn/banner.png", null);
        finishReading();
        try {
            assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "settings_top"), 200).path("kind"))).isEqualTo("DIRECT");
            jdbc.update("UPDATE ad_slot_switches SET enabled=false WHERE slot_key='settings_top'");
            assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "settings_top"), 200).path("kind"))).isEqualTo("NONE");
            assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "home_top"), 200).path("kind"))).isEqualTo("NETWORK");
            jdbc.update("UPDATE ad_slot_switches SET enabled=true WHERE slot_key='settings_top'");
            assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "settings_top"), 200).path("kind"))).isEqualTo("DIRECT");
        } finally {
            jdbc.update("UPDATE ad_slot_switches SET enabled=true");
        }
    }

    @Test
    @DisplayName("전면 칸은 스위치 줄이 없으면 NONE, enabled=true 줄을 넣으면 AdMob(NETWORK) — 학원 광고가 있어도 붙이지 않는다 (SOMA-1085)")
    void fullScreenSlotNeedsASwitchRow() throws Exception {
        insertAd("direct", "{reading_done_full}", "all", "https://cdn/banner.png", null);
        finishReading();
        try {
            assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "reading_done_full"), 200).path("kind"))).isEqualTo("NONE");
            jdbc.update("INSERT INTO ad_slot_switches(slot_key, enabled) VALUES ('reading_done_full', true)");
            var pick = json(get("/v2/ads").param("slot", "reading_done_full"), 200);
            assertThat(LenientJson.asText(pick.path("kind"))).isEqualTo("NETWORK");
            assertThat(pick.path("ad").isNull()).isTrue();
            jdbc.update("UPDATE ad_slot_switches SET enabled=false WHERE slot_key='reading_done_full'");
            assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "reading_done_full"), 200).path("kind"))).isEqualTo("NONE");
        } finally {
            jdbc.update("DELETE FROM ad_slot_switches WHERE slot_key='reading_done_full'");
        }
    }

    @Test
    @DisplayName("팝업 칸은 스위치 줄이 있어야 켜지고 직접 광고만 준다 — 오늘 노출을 남기면 그날은 NONE (SOMA-1191)")
    void homePopup() throws Exception {
        UUID direct = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ads(id,kind,slots,audience,advertiser_name,image_banner,image_popup,link_url,share_percent)
                VALUES (?,'direct','{home_popup}','all','극예술연구회','https://cdn/banner.png','https://cdn/popup.png',
                        'https://example.com',100)
                """, direct);
        finishReading();
        try {
            assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "home_popup"), 200).path("kind"))).isEqualTo("NONE");
            jdbc.update("INSERT INTO ad_slot_switches(slot_key, enabled) VALUES ('home_popup', true)");
            var pick = json(get("/v2/ads").param("slot", "home_popup"), 200);
            assertThat(LenientJson.asText(pick.path("kind"))).isEqualTo("DIRECT");
            assertThat(LenientJson.asText(pick.path("size"))).isEqualTo("POPUP");
            assertThat(LenientJson.asInt(pick.path("width"))).isEqualTo(300);
            assertThat(LenientJson.asInt(pick.path("height"))).isEqualTo(400);
            assertThat(LenientJson.asText(pick.path("ad").path("image_url"))).isEqualTo("https://cdn/popup.png");

            json(post("/v2/ads/" + direct + "/events").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"slot\":\"home_popup\",\"event\":\"impression\"}"), 204);
            assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "home_popup"), 200).path("kind"))).isEqualTo("NONE");
            // 어제 노출은 세지 않는다
            jdbc.update("UPDATE ad_events SET day = day - 1 WHERE slot='home_popup'");
            assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "home_popup"), 200).path("kind"))).isEqualTo("DIRECT");

            // 직접 광고가 없으면 우리 앱 광고가 있어도 NONE
            jdbc.update("UPDATE ads SET status='paused' WHERE id=?", direct);
            insertAd("house", "{home_popup}", "all", null, "/pro");
            assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "home_popup"), 200).path("kind"))).isEqualTo("NONE");
        } finally {
            jdbc.update("DELETE FROM ad_slot_switches WHERE slot_key='home_popup'");
        }
    }

    @Test
    @DisplayName("노출은 하루 한 번, 클릭은 누를 때마다 남는다. 없는 광고 404, 모르는 칸·사건 422")
    void events() throws Exception {
        UUID ad = insertAd("direct", "{home_top}", "all", "https://cdn/b.png", null);
        String impression = "{\"slot\":\"home_top\",\"event\":\"impression\"}";
        String click = "{\"slot\":\"home_top\",\"event\":\"click\"}";
        for (String body : List.of(impression, impression, click, click)) {
            json(post("/v2/ads/" + ad + "/events").contentType(MediaType.APPLICATION_JSON).content(body), 204);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ad_events WHERE event='impression'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ad_events WHERE event='click'", Integer.class)).isEqualTo(2);

        assertThat(LenientJson.asText(json(post("/v2/ads/" + UUID.randomUUID() + "/events").contentType(MediaType.APPLICATION_JSON)
                .content(click), 404).path("detail"))).isEqualTo("ad_not_found");
        json(post("/v2/ads/" + ad + "/events").contentType(MediaType.APPLICATION_JSON)
                .content("{\"slot\":\"nope\",\"event\":\"click\"}"), 422);
        json(post("/v2/ads/" + ad + "/events").contentType(MediaType.APPLICATION_JSON)
                .content("{\"slot\":\"home_top\",\"event\":\"view\"}"), 422);
        json(get("/v2/ads").param("slot", "nope"), 422);
        json(get("/v2/ads"), 422);
    }

    @Test
    @DisplayName("10분에 5개까지만 내보내고 그 뒤는 NONE, NONE 은 기록하지 않으며, 창이 지나면 다시 나온다")
    void frequencyCap() throws Exception {
        jdbc.update("UPDATE ad_settings SET window_cap=5,first_day_cap=3");
        jdbc.update("UPDATE users SET created_at=now() - interval '3 days' WHERE id=?", user);
        finishReading();
        for (int i = 0; i < 5; i++) {
            assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "home_top"), 200).path("kind"))).isEqualTo("NETWORK");
        }
        assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "home_top"), 200).path("kind"))).isEqualTo("NONE");
        assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "settings_top"), 200).path("kind"))).isEqualTo("NONE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ad_serves WHERE user_id=?", Integer.class, user)).isEqualTo(5);
        jdbc.update("UPDATE ad_serves SET served_at = now() - interval '11 minutes' WHERE user_id=?", user);
        assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "home_top"), 200).path("kind"))).isEqualTo("NETWORK");
    }

    @Test
    @DisplayName("가입 24시간 이내는 첫날 상한(3개)을 쓴다")
    void firstDayCap() throws Exception {
        jdbc.update("UPDATE ad_settings SET window_cap=5,first_day_cap=3");
        jdbc.update("UPDATE users SET created_at=now() - interval '2 hours' WHERE id=?", user);
        finishReading();
        for (int i = 0; i < 3; i++) {
            assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "home_top"), 200).path("kind"))).isEqualTo("NETWORK");
        }
        assertThat(LenientJson.asText(json(get("/v2/ads").param("slot", "home_top"), 200).path("kind"))).isEqualTo("NONE");
    }
}
