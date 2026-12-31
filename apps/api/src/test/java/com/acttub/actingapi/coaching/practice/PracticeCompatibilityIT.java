package com.acttub.actingapi.coaching.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;

import com.acttub.actingapi.account.auth.JwtService;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.MovedLegacyPractice;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * specs/practice 「0.1.0 스키마 전환」 — <b>옛 연습의 앞선 대화를 읽는 경로</b>를 HTTP 로 본다.
 *
 * <p>옛 연습은 모두 새 표로 옮겼다. 옮길 때 대화는 가장 최근 하나만 대화 표로 갔고, 그보다 앞선 대화와 그 노트는 회차 행의
 * 앞선 대화(V109)에 있다. 조회 API 가 그것을 <b>같은 응답 모양</b>으로 내는지와 옮긴 값을 고치지 않는지가 여기서 보는 전부다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
class PracticeCompatibilityIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    JwtService jwt;
    private UUID member;
    private String bearer;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        member = member();
        bearer = "Bearer " + jwt.issueAccessToken(member).value();
    }

    @Test
    @DisplayName("practice.note: 노트 표에 노트가 없는 회차는 앞선 대화에 남은 노트가 새 조회 경로에서 온다 — 기존 갈래는 "
            + "format legacy 로 종류를 그대로 두고 옛 공개 필드가 원문으로 그대로 실린다")
    void practiceNote_readsTheNoteOfAnEarlierConversation() throws Exception {
        UUID practice = MovedLegacyPractice.practice(jdbc, member, "videos/note.mp4");
        UUID older = UUID.randomUUID();
        MovedLegacyPractice.earlierConversation(jdbc, practice, """
                {"id":"%s","summary_id":null,"status":"closed","close_reason":null,"state_revision":3,
                 "created_at":"2026-09-01T00:00:00+00:00","messages":[],
                 "note":{"id":"%s","report_type":"expression","source_revision":3,"created_at":"2026-09-01T00:10:00+00:00",
                         "report":{"report_type":"expression","title":"옛 노트 제목","next_step":"호흡을 한 박자 늦춘다","next_take":"한 걸음 다가가기"}}}
                """.formatted(older, UUID.randomUUID()));
        MovedLegacyPractice.latestConversation(jdbc, practice, "2026-09-10 00:00:00+00");

        JsonNode note = json(get("/v2/practices/{id}/note", practice), 200);

        assertThat(note.path("format").stringValue(null)).isEqualTo("legacy");
        assertThat(note.path("kind").stringValue(null)).isEqualTo("expression");
        assertThat(note.path("title").stringValue(null)).isEqualTo("옛 노트 제목");
        assertThat(note.path("conversation_id").stringValue(null)).isEqualTo(older.toString());
        assertThat(LenientJson.intValue(note.path("source_revision"))).isEqualTo(3);
        assertThat(note.path("report").path("next_step").stringValue(null)).isEqualTo("호흡을 한 박자 늦춘다");
        assertThat(note.path("summary_quotes")).isEmpty();
        assertThat(json(get("/v2/practices/{id}/group", practice), 200).path("next_take").stringValue(null))
                .isEqualTo("한 걸음 다가가기");
    }

    @Test
    @DisplayName("practice.note: 앞선 대화의 노트에 원문(report)이 없어도 노트는 열린다 — 제목은 비고 나머지 칸은 그대로다")
    void practiceNote_anEarlierNoteWithoutReportStillOpens() throws Exception {
        UUID practice = MovedLegacyPractice.practice(jdbc, member, "videos/note.mp4");
        UUID older = UUID.randomUUID();
        MovedLegacyPractice.earlierConversation(jdbc, practice, """
                {"id":"%s","summary_id":null,"status":"closed","close_reason":null,"state_revision":3,
                 "created_at":"2026-09-01T00:00:00+00:00","messages":[],
                 "note":{"id":"%s","report_type":"expression","source_revision":3,"created_at":"2026-09-01T00:10:00+00:00"}}
                """.formatted(older, UUID.randomUUID()));
        MovedLegacyPractice.latestConversation(jdbc, practice, "2026-09-10 00:00:00+00");

        JsonNode note = json(get("/v2/practices/{id}/note", practice), 200);

        assertThat(note.path("format").stringValue(null)).isEqualTo("legacy");
        assertThat(note.path("kind").stringValue(null)).isEqualTo("expression");
        assertThat(note.path("title").isNull()).isTrue();
        assertThat(note.path("conversation_id").stringValue(null)).isEqualTo(older.toString());
        assertThat(LenientJson.intValue(note.path("source_revision"))).isEqualTo(3);
        assertThat(note.path("report").isNull()).isTrue();
    }

    @Test
    @DisplayName("practice.coach: 옛 자료의 복수 대화 회차 조회 — 대화 표로 간 가장 최근 하나가 대화이고 나머지는 "
            + "이전 대화 목록으로 온다. 이전 대화도 대화 조회로 열린다")
    void practiceCoach_readsTheOlderConversationsOfOneLegacyPractice() throws Exception {
        UUID practice = MovedLegacyPractice.practice(jdbc, member, "videos/talk.mp4");
        UUID older = UUID.randomUUID();
        MovedLegacyPractice.earlierConversation(jdbc, practice, """
                {"id":"%s","summary_id":null,"status":"closed","close_reason":"actor_finished","state_revision":0,
                 "created_at":"2026-09-01T00:00:00+00:00","note":null,
                 "messages":[{"turn_index":0,"role":"ai","text":"옛 대화의 첫 말","created_at":"2026-09-01T00:01:00+00:00"}]}
                """.formatted(older));
        UUID latest = MovedLegacyPractice.latestConversation(jdbc, practice, "2026-09-10 00:00:00+00", "무엇이 달라졌나요");

        JsonNode detail = json(get("/v2/practices/{id}", practice), 200);

        assertThat(detail.path("conversation_id").stringValue(null)).isEqualTo(latest.toString());
        assertThat(detail.path("previous_conversations")).hasSize(1);
        assertThat(detail.path("previous_conversations").get(0).path("id").stringValue(null))
                .isEqualTo(older.toString());
        assertThat(detail.path("previous_conversations").get(0).path("status").stringValue(null)).isEqualTo("closed");

        JsonNode opened = json(get("/v2/coach/conversations/{id}", older), 200);
        assertThat(opened.path("practice_id").stringValue(null)).isEqualTo(practice.toString());
        assertThat(opened.path("close_reason").stringValue(null)).as("옛 종료 사유 그대로").isEqualTo("actor_finished");
        assertThat(opened.path("messages")).hasSize(1);
        assertThat(opened.path("messages").get(0).path("role").stringValue(null)).isEqualTo("coach");
        assertThat(opened.path("messages").get(0).path("text").stringValue(null)).isEqualTo("옛 대화의 첫 말");
    }

    @Test
    @DisplayName("practice.coach: 앞선 대화는 열린 채 옮겨졌어도 이어 말할 수 없다 — closed 로 보여 화면이 답을 받지 않게 "
            + "한다. 옮긴 값은 그대로다")
    void practiceCoach_anOpenEarlierConversationIsShownClosed() throws Exception {
        UUID practice = MovedLegacyPractice.practice(jdbc, member, "videos/open.mp4");
        UUID open = UUID.randomUUID();
        MovedLegacyPractice.earlierConversation(jdbc, practice, """
                {"id":"%s","summary_id":null,"status":"open","close_reason":null,"state_revision":0,
                 "created_at":"2026-09-01T00:00:00+00:00","note":null,
                 "messages":[{"turn_index":0,"role":"ai","text":"무엇이 달라졌나요","created_at":"2026-09-01T00:01:00+00:00"}]}
                """.formatted(open));
        MovedLegacyPractice.latestConversation(jdbc, practice, "2026-09-10 00:00:00+00");

        // 쓰기 경로는 대화 표만 본다 — 앞선 대화에 답하면 404 다.
        json(post("/v2/coach/reply").content("{\"conversation_id\":\"" + open + "\",\"request_id\":\"" + UUID.randomUUID()
                + "\",\"text\":\"숨이 막혔어요\"}"), 404);

        JsonNode detail = json(get("/v2/practices/{id}", practice), 200);
        assertThat(detail.path("previous_conversations").get(0).path("id").stringValue(null)).isEqualTo(open.toString());
        assertThat(detail.path("previous_conversations").get(0).path("status").stringValue(null)).isEqualTo("closed");
        assertThat(json(get("/v2/coach/conversations/{id}", open), 200).path("status").stringValue(null)).isEqualTo("closed");
        assertThat(jdbc.queryForObject("""
                SELECT e->>'status' FROM practices p, jsonb_array_elements(p.previous_conversations) e WHERE p.id=?
                """, String.class, practice)).as("옮긴 값은 고치지 않는다").isEqualTo("open");
    }

    // --- 도우미 -------------------------------------------------------------

    private UUID member() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), id, "g-" + id);
        AccountFixtures.passGate(jdbc, id);
        return id;
    }

    private JsonNode json(MockHttpServletRequestBuilder request, int status) throws Exception {
        MockHttpServletResponse response = mvc.perform(request
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON))
                .andReturn()
                .getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return mapper.readTree(response.getContentAsString());
    }
}
