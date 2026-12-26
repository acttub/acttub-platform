package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.reading.reading.app.ActiChatModel;
import com.acttub.actingapi.reading.reading.domain.ActiChatRules;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.MutableClock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 액티한테 질문하기(reading.acti-chat, SOMA-1423)를 HTTP·실제 Postgres 로 본다 — 인증, 멱등, 남의 대본, 무료 한도, 커서, 대본 삭제와
 * 탈퇴 뒤의 줄. 무료 한도를 켠 조립이라 새 회원은 무료 한도가 걸린다. 모델은 가짜다.
 */
@SpringBootTest(properties = {
        "JWT_SECRET=test-secret",
        "BILLING_APP_ENABLED=true",
        "BILLING_FREE_LIMITS_ENABLED=true",
        "BILLING_LEGACY_SIGNUP_BEFORE=2000-01-01T00:00:00Z"})
@AutoConfigureMockMvc
@Import({MutableClock.Fixture.class, ActiChatIT.FakeModel.class})
class ActiChatIT {
    private static final OffsetDateTime PUBLISHED = OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeModel {
        static final List<String> INSTRUCTIONS = new CopyOnWriteArrayList<>();

        @Bean
        @Primary
        ActiChatModel fakeActiChatModel() {
            return (instruction, turns) -> {
                INSTRUCTIONS.add(instruction);
                return new ActiChatModel.Reply("""
                        <말풍선>「제 집입니다.」(p.1)는 당연하게 말해요.</말풍선>
                        <보기>해 볼게요
                        다음 줄은요?</보기>
                        """, "fake-model");
            };
        }
    }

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

    private UUID member;
    private String bearer;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users,consent_documents RESTART IDENTITY CASCADE");
        for (String type : List.of("terms", "privacy", "ai_analysis", "retention")) {
            jdbc.update("""
                    INSERT INTO consent_documents(id,type,version,title,body,required,published_at)
                    VALUES (?,?,'v1',?,?,?,?)
                    """, UUID.randomUUID(), type, type + " 제목", type + " 본문", !"retention".equals(type), PUBLISHED);
        }
        clock.set(Instant.parse("2026-12-26T03:00:00Z"));
        FakeModel.INSTRUCTIONS.clear();
        member = member();
        bearer = bearer(member);
    }

    @Test
    @DisplayName("토큰 없이 부르면 기록·보내기 모두 401 이다")
    void requiresLogin() throws Exception {
        assertThat(mvc.perform(get("/v2/acti-chat/messages")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(post("/v2/acti-chat/messages").contentType(MediaType.APPLICATION_JSON)
                .content(body(UUID.randomUUID(), "질문", null))).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    @DisplayName("새 질문은 201, 같은 request_id 는 200 으로 같은 본문이고 모델은 한 번만 불린다. 기록에 질문과 답이 오래된 순으로 있다")
    void sendAndReplay() throws Exception {
        UUID request = UUID.randomUUID();

        JsonNode first = json(post("/v2/acti-chat/messages").content(body(request, "오디션만 가면 떨려요", null)), 201);
        JsonNode again = json(post("/v2/acti-chat/messages").content(body(request, "오디션만 가면 떨려요", null)), 200);

        assertThat(again).isEqualTo(first);
        assertThat(FakeModel.INSTRUCTIONS).hasSize(1);
        assertThat(first.path("question").path("role").stringValue(null)).isEqualTo("actor");
        assertThat(first.path("answer").path("role").stringValue(null)).isEqualTo("acti");
        assertThat(first.path("answer").path("bubbles").get(0).stringValue(null)).isEqualTo("「제 집입니다.」는 당연하게 말해요.");
        assertThat(first.path("answer").path("choices")).hasSize(2);
        assertThat(first.path("free_limited").booleanValue()).isTrue();
        assertThat(first.path("daily_left").intValue()).isEqualTo(ActiChatRules.FREE_DAILY - 1);

        JsonNode history = json(get("/v2/acti-chat/messages"), 200);
        assertThat(history.path("messages")).hasSize(2);
        assertThat(history.path("messages").get(0).path("id")).isEqualTo(first.path("question").path("id"));
        assertThat(history.path("messages").get(1).path("id")).isEqualTo(first.path("answer").path("id"));
        assertThat(history.path("has_more").booleanValue()).isFalse();
    }

    @Test
    @DisplayName("남의 대본은 404 script_not_found 이고 줄이 남지 않는다. 내 대본은 인용 위치를 주고, 대본을 지우면 script_id·script_title 이 null 이 된다")
    void attachedScript() throws Exception {
        UUID other = member();
        UUID theirs = script(other);
        perform(post("/v2/acti-chat/messages").content(body(UUID.randomUUID(), "질문", theirs)), 404);
        assertThat(rows()).isZero();

        UUID mine = script(member);
        JsonNode sent = json(post("/v2/acti-chat/messages").content(body(UUID.randomUUID(), "이 장면 어떻게 해요?", mine)), 201);
        JsonNode quote = sent.path("answer").path("quotes").get(0);
        assertThat(quote.path("text").stringValue(null)).isEqualTo("제 집입니다.");
        assertThat(quote.path("line_index").intValue()).isEqualTo(1);
        assertThat(sent.path("answer").path("bubbles").get(0).stringValue(null)).contains("(p.1)");
        assertThat(sent.path("question").path("script_title").stringValue(null)).isEqualTo("낯선 손님");
        assertThat(FakeModel.INSTRUCTIONS.getLast()).contains("지민: 제 집입니다.");

        perform(delete("/v2/reading/scripts/{id}", mine), 204);
        JsonNode history = json(get("/v2/acti-chat/messages"), 200);
        assertThat(history.path("messages")).hasSize(2).allSatisfy(message -> {
            assertThat(message.path("script_id").isNull()).isTrue();
            assertThat(message.path("script_title").isNull()).isTrue();
        });
    }

    @Test
    @DisplayName("무료 한도가 걸리는 회원이 오늘 10개를 보냈으면 11번째는 429 free_acti_chat_daily_limit 이고 줄이 늘지 않는다")
    void freeDailyLimit() throws Exception {
        for (int i = 0; i < ActiChatRules.FREE_DAILY; i++) {
            jdbc.update("INSERT INTO acti_chat_messages(id,user_id,request_id,role,body,created_at) VALUES (?,?,?,'actor','질문',?)",
                    UUID.randomUUID(), member, UUID.randomUUID(), Timestamp.from(clock.instant().minusSeconds(60)));
        }

        MockHttpServletResponse limited = perform(post("/v2/acti-chat/messages").content(body(UUID.randomUUID(), "질문", null)), 429);

        assertThat(mapper.readTree(limited.getContentAsString()).path("detail").stringValue(null)).isEqualTo("free_acti_chat_daily_limit");
        assertThat(rows()).isEqualTo(ActiChatRules.FREE_DAILY);
        assertThat(json(get("/v2/acti-chat/messages"), 200).path("daily_left").intValue()).isZero();
    }

    @Test
    @DisplayName("커서로 더 앞의 기록을 받는다. 남의 메시지 id 는 422 acti_chat_invalid_cursor, limit 51 은 422")
    void cursorPaging() throws Exception {
        for (int i = 0; i < 3; i++) {
            json(post("/v2/acti-chat/messages").content(body(UUID.randomUUID(), "질문 " + i, null)), 201);
        }

        JsonNode latest = json(get("/v2/acti-chat/messages").param("limit", "4"), 200);
        assertThat(latest.path("messages")).hasSize(4);
        assertThat(latest.path("has_more").booleanValue()).isTrue();
        assertThat(latest.path("messages").get(0).path("text").stringValue(null)).isEqualTo("질문 1");
        String oldest = latest.path("messages").get(0).path("id").stringValue(null);
        JsonNode earlier = json(get("/v2/acti-chat/messages").param("before", oldest).param("limit", "4"), 200);
        assertThat(earlier.path("messages")).hasSize(2);
        assertThat(earlier.path("messages").get(0).path("text").stringValue(null)).isEqualTo("질문 0");
        assertThat(earlier.path("has_more").booleanValue()).isFalse();

        UUID other = member();
        String theirs = json(post("/v2/acti-chat/messages").content(body(UUID.randomUUID(), "남의 질문", null)), bearer(other), 201)
                .path("question").path("id").stringValue(null);
        MockHttpServletResponse invalid = perform(get("/v2/acti-chat/messages").param("before", theirs), 422);
        assertThat(mapper.readTree(invalid.getContentAsString()).path("detail").stringValue(null)).isEqualTo("acti_chat_invalid_cursor");
        perform(get("/v2/acti-chat/messages").param("limit", "51"), 422);
    }

    @Test
    @DisplayName("탈퇴하면 그 사람의 채팅 줄이 모두 지워진다")
    void withdrawalErasesChat() throws Exception {
        json(post("/v2/acti-chat/messages").content(body(UUID.randomUUID(), "질문", null)), 201);
        assertThat(rows()).isEqualTo(2);

        perform(delete("/v2/me"), 200);

        assertThat(rows()).isZero();
    }

    private UUID script(UUID owner) {
        UUID script = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO scripts(id,user_id,title,raw_text,source,request_id,request_fingerprint)
                VALUES (?,?,'낯선 손님','원문','paste',?,?)
                """, script, owner, UUID.randomUUID(), "a".repeat(64));
        UUID character = UUID.randomUUID();
        jdbc.update("INSERT INTO script_characters(id,script_id,name,sort_order) VALUES (?,?,'지민',0)", character, script);
        jdbc.update("INSERT INTO script_lines(id,script_id,ordinal,kind,text) VALUES (?,?,1,'direction','문을 연다')",
                UUID.randomUUID(), script);
        jdbc.update("INSERT INTO script_lines(id,script_id,ordinal,kind,character_id,text) VALUES (?,?,2,'dialogue',?,'제 집입니다.')",
                UUID.randomUUID(), script, character);
        return script;
    }

    private int rows() {
        return jdbc.queryForObject("SELECT count(*) FROM acti_chat_messages WHERE user_id = ?", Integer.class, member);
    }

    private String body(UUID requestId, String text, UUID scriptId) throws Exception {
        var node = mapper.createObjectNode().put("request_id", requestId.toString()).put("text", text);
        if (scriptId != null) {
            node.put("script_id", scriptId.toString());
        }
        return mapper.writeValueAsString(node);
    }

    private UUID member() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), id, "g-" + id);
        AccountFixtures.passGate(jdbc, id);
        return id;
    }

    private String bearer(UUID userId) {
        return "Bearer " + jwt.issueAccessToken(userId).value();
    }

    private JsonNode json(MockHttpServletRequestBuilder request, int status) throws Exception {
        return json(request, bearer, status);
    }

    private JsonNode json(MockHttpServletRequestBuilder request, String authorization, int status) throws Exception {
        return mapper.readTree(perform(request, authorization, status).getContentAsString());
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, int status) throws Exception {
        return perform(request, bearer, status);
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, String authorization, int status)
            throws Exception {
        MockHttpServletResponse response = mvc.perform(request
                        .header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON))
                .andReturn()
                .getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return response;
    }
}
