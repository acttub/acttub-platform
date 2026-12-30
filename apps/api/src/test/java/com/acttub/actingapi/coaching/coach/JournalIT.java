package com.acttub.actingapi.coaching.coach;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.account.auth.JwtService;
import com.acttub.actingapi.account.profile.ProfileService;
import com.acttub.actingapi.notification.push.PracticeReminderRepository;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.MutableClock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * practice.journal 배우 일지 — HTTP 와 실제 Postgres 로 만들기·읽기·고치기·소유권·탈퇴·코칭 숙제 알림을 본다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
@Import(MutableClock.Fixture.class)
class JournalIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    JwtService jwt;
    @Autowired
    ProfileService accounts;
    @Autowired
    PracticeReminderRepository reminders;
    @Autowired
    MutableClock clock;

    private UUID member;
    private String bearer;
    private UUID practice;

    private static final String ANSWERS = """
            {"answers":{"feeling":{"choice":"떨렸어요","text":" 낮게 하니까 오히려 더 떨렸어요 "},
             "unknown":{"none":false,"text":"앞 대사가 화난 건지 모르겠어요"},
             "next":{"undecided":false,"text":"앞 대사부터 상대를 보며 말하기"},
             "review":"소리 안 질러도 붙잡을 수 있었다"}}""";

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        clock.set(Instant.parse("2026-10-23T00:00:00Z"));
        member = member();
        bearer = bearer(member);
        practice = practice(member);
        conversation(practice);
    }

    @Test
    @DisplayName("practice.journal: 답 4개로 만들면 201 — 배우 답은 그대로, 자동 칸은 비어 있고 ready 다. 두 번째는 다시 만들지 않고 200")
    void create_keepsAnswersAndLeavesTheDraftEmpty() throws Exception {
        JsonNode made = json(post("/v2/practices/{id}/journal", practice).content(ANSWERS), 201);

        assertThat(LenientJson.asText(made.path("draft_status"))).isEqualTo("ready");
        assertThat(LenientJson.asText(made.path("answers").path("feeling").path("text"))).isEqualTo("낮게 하니까 오히려 더 떨렸어요");
        assertThat(LenientJson.asText(made.path("answers").path("next").path("text"))).isEqualTo("앞 대사부터 상대를 보며 말하기");
        assertThat(made.path("practice")).isEmpty();
        assertThat(made.path("character")).isEmpty();
        assertThat(made.path("feedback")).isEmpty();
        assertThat(made.path("purpose").isNull()).isTrue();
        assertThat(LenientJson.asText(made.path("title"))).isEqualTo("카페 이별");

        JsonNode again = json(post("/v2/practices/{id}/journal", practice).content("{\"answers\":{}}"), 200);
        assertThat(LenientJson.asText(again.path("id"))).isEqualTo(LenientJson.asText(made.path("id")));
        assertThat(LenientJson.asText(json(get("/v2/practices/{id}/journal", practice), 200).path("answers").path("review")))
                .isEqualTo("소리 안 질러도 붙잡을 수 있었다");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM actor_journals", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("practice.journal: 대화가 없는 회차에도 일지를 만든다. 옛 값 skipped 는 CHECK 가 막는다")
    void create_withoutConversationIsReadyAndSkippedIsRejected() throws Exception {
        UUID quiet = practice(member);
        JsonNode made = json(post("/v2/practices/{id}/journal", quiet).content(ANSWERS), 201);
        assertThat(LenientJson.asText(made.path("draft_status"))).isEqualTo("ready");
        assertThat(made.path("practice")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT draft_status FROM actor_journals WHERE practice_id=?", String.class, quiet))
                .isEqualTo("ready");

        assertThatThrownBy(() -> jdbc.update("UPDATE actor_journals SET draft_status='skipped' WHERE practice_id=?", quiet))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_actor_journals_draft_status");
    }

    @Test
    @DisplayName("practice.journal: 고치면 배우 답·줄을 바꾸고 edited_at 을 찍는다. 빈 줄은 지운다")
    void update_replacesAndStampsEdit() throws Exception {
        perform(post("/v2/practices/{id}/journal", practice).content(ANSWERS), 201);
        JsonNode edited = json(put("/v2/practices/{id}/journal", practice).content("""
                {"answers":{"feeling":null,"unknown":{"none":true,"text":null},"next":{"undecided":false,"text":"고친 다음"},
                 "review":"고친 후기"},
                 "practice":[{"text":"고친 연습","basis":"discussed"},{"text":"  ","basis":null}],
                 "character":[{"aspect":"wants","text":"붙잡기"}],
                 "feedback":[{"text":"고친 피드백","giver":"coach","at":31}]}"""), 200);

        assertThat(LenientJson.asText(edited.path("answers").path("review"))).isEqualTo("고친 후기");
        assertThat(edited.path("answers").path("feeling").isNull()).isTrue();
        assertThat(edited.path("practice")).hasSize(1);
        assertThat(LenientJson.asInt(edited.path("feedback").get(0).path("at"))).isEqualTo(31);
        assertThat(edited.path("edited_at").isNull()).isFalse();
    }

    @Test
    @DisplayName("practice.journal: 남의 것·없는 것은 404 — 만들기는 practice_not_found, 읽기·고치기는 journal_not_found. 본문이 틀리면 422")
    void ownershipAndValidation() throws Exception {
        UUID stranger = member();
        UUID theirs = practice(stranger);
        assertThat(LenientJson.asText(json(post("/v2/practices/{id}/journal", theirs).content(ANSWERS), 404).path("detail")))
                .isEqualTo("practice_not_found");
        assertThat(LenientJson.asText(json(get("/v2/practices/{id}/journal", practice), 404).path("detail")))
                .isEqualTo("journal_not_found");
        assertThat(LenientJson.asText(json(put("/v2/practices/{id}/journal", practice).content(
                "{\"answers\":{},\"practice\":[],\"character\":[],\"feedback\":[]}"), 404).path("detail")))
                .isEqualTo("journal_not_found");
        perform(post("/v2/practices/{id}/journal", practice).content("{\"answers\":{\"review\":\"%s\"}}".formatted("가".repeat(301))), 422);
        perform(post("/v2/practices/{id}/journal", practice).content("{\"answers\":{},\"extra\":1}"), 422);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM actor_journals", Integer.class)).isZero();
    }

    @Test
    @DisplayName("목록·묶음 조회·수정은 같은 회차의 일지를 먼저 쓰고, 배우가 비우면 노트로 돌아간다")
    void groupNextTakeFollowsJournalEdits() throws Exception {
        JsonNode note = json(get("/v2/practices/{id}/note", practice), 200);
        assertThat(json(get("/v2/practices"), 200).at("/groups/0/next_take")).isEqualTo(note.path("next_take"));
        perform(post("/v2/practices/{id}/journal", practice).content(ANSWERS), 201);
        assertThat(json(get("/v2/practices"), 200).at("/groups/0/next_take").stringValue(null)).isEqualTo("앞 대사부터 상대를 보며 말하기");
        JsonNode edited = json(put("/v2/practices/{id}/journal", practice).content("""
                {"answers":{"next":{"undecided":false,"text":"  빛을 보고 멈추기  "}},"practice":[],"character":[],"feedback":[]}
                """), 200).at("/answers/next/text");
        assertThat(edited.stringValue(null)).isEqualTo("빛을 보고 멈추기");
        assertThat(json(get("/v2/practices"), 200).at("/groups/0/next_take")).isEqualTo(edited);
        assertThat(json(get("/v2/practices/{id}/group", practice), 200).path("next_take")).isEqualTo(edited);
        assertThat(json(patch("/v2/practices/{id}/group", practice).content("{\"hidden\":true}"), 200).path("next_take"))
                .isEqualTo(edited);
        assertThat(json(get("/v2/practices?filter=hidden"), 200).at("/groups/0/next_take")).isEqualTo(edited);
        perform(put("/v2/practices/{id}/journal", practice).content("""
                {"answers":{},"practice":[],"character":[],"feedback":[]}
                """), 200);
        assertThat(json(get("/v2/practices/{id}/group", practice), 200).path("next_take")).isEqualTo(note.path("next_take"));
    }

    @Test
    @DisplayName("묶음의 가장 최근 제안을 고른다. 빈 회차·옛 숨김·다른 회원의 일지는 끼어들지 않는다")
    void groupNextTakeUsesLatestVisibleSuggestion() throws Exception {
        UUID second = practice(member);
        jdbc.update("UPDATE practices SET root_id=?, ordinal=2 WHERE id=?", practice, second);
        UUID third = practice(member);
        jdbc.update("UPDATE practices SET root_id=?, ordinal=3 WHERE id=?", practice, third);
        perform(post("/v2/practices/{id}/journal", second).content(ANSWERS), 201);
        assertThat(json(get("/v2/practices"), 200).at("/groups/0/next_take").stringValue(null)).isEqualTo("앞 대사부터 상대를 보며 말하기");
        UUID quiet = practice(member);
        JsonNode groups = json(get("/v2/practices"), 200).path("groups");
        assertThat(groups).hasSize(2);
        for (JsonNode group : groups) {
            if (group.path("root_id").stringValue(null).equals(quiet.toString())) {
                assertThat(group.path("next_take").isNull()).isTrue();
            } else {
                assertThat(group.path("next_take").stringValue(null)).isEqualTo("앞 대사부터 상대를 보며 말하기");
            }
        }
        jdbc.update("UPDATE practices SET legacy_hidden_at=now() WHERE id=?", second);
        assertThat(json(get("/v2/practices/{id}/group", practice), 200).path("next_take").stringValue(null))
                .isEqualTo("대사가 끝나도 시선을 두고 찍어보세요");
        bearer = bearer(member());
        assertThat(json(get("/v2/practices"), 200).path("groups")).isEmpty();
        perform(get("/v2/practices/{id}/group", practice), 404);
    }

    @Test
    @DisplayName("코칭 숙제 알림은 일지의 「다음에 해 볼 것」을 노트 제안보다 먼저 쓴다. 탈퇴하면 일지는 지운다")
    void homeworkPrefersJournalAndWithdrawalErases() throws Exception {
        assertThat(reminders.latestHomework(member).nextTake()).isEqualTo("대사가 끝나도 시선을 두고 찍어보세요");
        perform(post("/v2/practices/{id}/journal", practice).content(ANSWERS), 201);
        assertThat(reminders.latestHomework(member).nextTake()).isEqualTo("앞 대사부터 상대를 보며 말하기");

        accounts.withdraw(member);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM actor_journals", Integer.class)).isZero();
    }

    // --- 도우미 -------------------------------------------------------------

    private String bearer(UUID userId) {
        return "Bearer " + jwt.issueAccessToken(userId).value();
    }

    private UUID member() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), id, "g-" + id);
        AccountFixtures.passGate(jdbc, id);
        return id;
    }

    private UUID practice(UUID owner) {
        UUID videoId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms)
                VALUES (?,?,?,'video/mp4',1000,12000)
                """, videoId, owner, "videos/" + owner + "/" + videoId + ".mp4");
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,
                                      blockage_kind,sub_branch,situation,title)
                VALUES (?,?,?,?,1,'closed','three_layers_v1','표현','감정','문 앞에서 돌아선다','카페 이별')
                """, id, owner, videoId, id);
        return id;
    }

    /** 닫힌 대화(코치 질문·배우 답·코치 제안)와 그 노트. */
    private void conversation(UUID practiceId) {
        UUID conversation = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO coach_conversations(id,practice_id,start_request_id,status,close_reason,closed_at)
                VALUES (?,?,?,'closed','user_ended',now())
                """, conversation, practiceId, UUID.randomUUID());
        String[][] turns = {{"ai", "상대한테서 뭘 얻고 싶었어요?"}, {"actor", "상대 눈을 보면서 낮게 말해 봤어요."},
            {"ai", "앞 대사부터 붙잡듯 말해 봐도 좋아요."}};
        for (int i = 0; i < turns.length; i++) {
            jdbc.update("INSERT INTO coach_messages(id,conversation_id,turn_index,role,text) VALUES (?,?,?,?,?)",
                    UUID.randomUUID(), conversation, i, turns[i][0], turns[i][1]);
        }
        jdbc.update("""
                INSERT INTO coach_notes(id,conversation_id,format,kind,title,next_take,source_revision)
                VALUES (?,?,'v2','action','기다리는 시선','대사가 끝나도 시선을 두고 찍어보세요',3)
                """, UUID.randomUUID(), conversation);
    }

    private JsonNode json(MockHttpServletRequestBuilder request, int status) throws Exception {
        return mapper.readTree(perform(request, status).getContentAsString());
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, int status) throws Exception {
        MockHttpServletResponse response = mvc.perform(request
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON))
                .andReturn()
                .getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return response;
    }
}
