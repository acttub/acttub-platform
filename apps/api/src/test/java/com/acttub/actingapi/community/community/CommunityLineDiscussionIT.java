package com.acttub.actingapi.community.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.support.AccountFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 대사별 이야기(SOMA-1308): 글을 챌린지 id 로 묶고, 같은 문구의 다른 챌린지와 섞이지 않는다. */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
class CommunityLineDiscussionIT {
    private static final UUID VIEWER = UUID.fromString("00000000-0000-4000-8000-000000000501");
    private static final UUID OTHER = UUID.fromString("00000000-0000-4000-8000-000000000502");
    private static final String SAME_LINE = "가지 마.";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    JwtService jwt;
    @Autowired
    ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        jdbc.execute("TRUNCATE TABLE challenges CASCADE");
        insertUser(VIEWER, "viewer");
        insertUser(OTHER, "other");
    }

    @Test
    void postsAreGroupedByChallengeIdEvenWhenTheLineTextIsTheSame() throws Exception {
        UUID first = challenge(SAME_LINE, "visible", false);
        UUID second = challenge(SAME_LINE, "visible", false);

        JsonNode inFirst = write(VIEWER, "첫 번째 대사 질문", first);
        JsonNode inSecond = write(OTHER, "두 번째 대사 해석", second);
        write(OTHER, "일반 글", null);

        assertThat(inFirst.path("challenge").path("id").stringValue(null)).isEqualTo(first.toString());
        assertThat(inFirst.path("challenge").path("line").stringValue(null)).isEqualTo(SAME_LINE);
        assertThat(inSecond.path("challenge").path("id").stringValue(null)).isEqualTo(second.toString());

        assertThat(titles(list(VIEWER, first))).containsExactly("첫 번째 대사 질문");
        assertThat(titles(list(VIEWER, second))).containsExactly("두 번째 대사 해석");
        assertThat(titles(list(VIEWER, null))).hasSize(3);
    }

    @Test
    void aPostWithoutAChallengeCarriesNullAndAnEmptyLineListIsEmpty() throws Exception {
        UUID empty = challenge("아무도 안 쓴 대사", "visible", false);
        JsonNode plain = write(VIEWER, "일반 글", null);

        assertThat(plain.has("challenge")).isTrue();
        assertThat(plain.path("challenge").isNull()).isTrue();
        assertThat(list(VIEWER, empty).path("posts")).isEmpty();
    }

    @Test
    void anUnknownHiddenOrDeletedChallengeCannotBeLinked() throws Exception {
        for (UUID target : List.of(UUID.randomUUID(), challenge("a", "hidden", false), challenge("b", "visible", true))) {
            MockHttpServletResponse response = writeRaw(VIEWER, "안 됨", target);
            assertThat(response.getStatus()).isEqualTo(404);
            assertThat(response.getContentAsString()).contains("challenge_not_found");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_posts", Integer.class)).isZero();
    }

    @Test
    void whenTheChallengeLaterGetsHiddenItsPostsLeaveTheLineListAndLoseTheLine() throws Exception {
        UUID id = challenge(SAME_LINE, "visible", false);
        JsonNode created = write(VIEWER, "질문", id);
        jdbc.update("UPDATE challenges SET moderation = 'hidden' WHERE id = ?", id);

        assertThat(list(VIEWER, id).path("posts")).isEmpty();
        JsonNode detail = json(mvc.perform(get("/v2/community/posts/{id}", created.path("id").stringValue(null))
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getContentAsString());
        assertThat(detail.path("challenge").isNull()).isTrue();
    }

    @Test
    void blockedAuthorsDoNotShowInTheLineList() throws Exception {
        UUID id = challenge(SAME_LINE, "visible", false);
        write(OTHER, "차단될 글", id);
        write(VIEWER, "내 글", id);
        mvc.perform(post("/v2/community/blocks").header("Authorization", bearer(VIEWER))
                .contentType(MediaType.APPLICATION_JSON).content("{\"user_id\":\"" + OTHER + "\"}"));

        assertThat(titles(list(VIEWER, id))).containsExactly("내 글");
    }

    @Test
    void theRecruitingFilterStillAppliesInsideALineList() throws Exception {
        UUID id = challenge(SAME_LINE, "visible", false);
        write(OTHER, "대사에 묶인 일반 글", id);
        write(OTHER, "대사에 묶인 모집 글", id);
        // 앱에는 모집 글을 대사에 묶는 길이 없지만, 두 조건을 함께 보내면 둘 다 걸려야 한다.
        jdbc.update("""
                INSERT INTO community_partner_recruitments(post_id, roles, time_slots, practice_mode, status)
                SELECT id, '상대역', '저녁', 'online', 'open' FROM community_posts WHERE title = '대사에 묶인 모집 글'
                """);
        write(OTHER, "일반 글", null);

        JsonNode page = json(mvc.perform(get("/v2/community/posts").header("Authorization", bearer(VIEWER))
                        .param("challenge_id", id.toString()).param("recruiting", "true"))
                .andReturn().getResponse().getContentAsString());

        assertThat(titles(page)).containsExactly("대사에 묶인 모집 글");
    }

    private JsonNode write(UUID author, String title, UUID challengeId) throws Exception {
        MockHttpServletResponse response = writeRaw(author, title, challengeId);
        assertThat(response.getStatus()).isEqualTo(201);
        return json(response.getContentAsString());
    }

    private MockHttpServletResponse writeRaw(UUID author, String title, UUID challengeId) throws Exception {
        String challenge = challengeId == null ? "" : ",\"challenge_id\":\"" + challengeId + "\"";
        return mvc.perform(post("/v2/community/posts")
                        .header("Authorization", bearer(author))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category_slug\":\"question\",\"title\":\"" + title + "\",\"body\":\"본문\"" + challenge + "}"))
                .andReturn().getResponse();
    }

    private JsonNode list(UUID viewer, UUID challengeId) throws Exception {
        var request = get("/v2/community/posts").header("Authorization", bearer(viewer)).param("limit", "50");
        if (challengeId != null) {
            request = request.param("challenge_id", challengeId.toString());
        }
        return json(mvc.perform(request).andReturn().getResponse().getContentAsString());
    }

    private static List<String> titles(JsonNode page) {
        List<String> result = new ArrayList<>();
        page.path("posts").forEach(item -> result.add(item.path("title").stringValue(null)));
        return result;
    }

    private UUID challenge(String line, String moderation, boolean deleted) {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO challenges(id,line,work,duration_days,origin,request_id,request_fingerprint,starts_at,ends_at,moderation,deleted_at)
                VALUES (?,?,'창작',7,'team',?,?,?,?,?,?)
                """, id, line, UUID.randomUUID(), "0".repeat(64), Timestamp.from(now.minus(1, ChronoUnit.DAYS)),
                Timestamp.from(now.plus(6, ChronoUnit.DAYS)), moderation, deleted ? Timestamp.from(now) : null);
        return id;
    }

    private void insertUser(UUID id, String nickname) {
        jdbc.update("INSERT INTO users(id, email, status) VALUES (?, NULL, 'active')", id);
        AccountFixtures.passGate(jdbc, id);
        jdbc.update("UPDATE user_profiles SET name = ? WHERE user_id = ?", nickname, id);
    }

    private String bearer(UUID userId) {
        return "Bearer " + jwt.issueAccessToken(userId).value();
    }

    private JsonNode json(String body) throws Exception {
        return mapper.readTree(body);
    }
}
