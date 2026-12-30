package com.acttub.actingapi.community.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.OffsetDateTime;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 게시판 기능 둘 이상이 겹치는 자리: 답글·익명·차단·알림·대사별 이야기·모집·제목 없는 글. */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
class CommunityCombinedFeaturesIT {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    UUID viewer;
    UUID blocked;
    UUID third;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        jdbc.execute("TRUNCATE TABLE challenges CASCADE");
        viewer = member("보는이");
        blocked = member("차단된이");
        third = member("제삼자");
    }

    /** 차단으로 보이지 않는 실명 댓글에는 답할 수 없고, 답은 없는 댓글과 똑같다. 익명 댓글에는 차단과 무관하게 답한다. */
    @Test
    void replyingToACommentHiddenByABlockAnswersLikeAMissingComment() throws Exception {
        String discussion = write(third, "{\"category_slug\":\"free\",\"body\":\"이야기해요\"}");
        String root = comment(third, discussion, "보이는 상위 댓글", false, null);
        block(viewer, blocked);
        String named = comment(blocked, discussion, "실명 댓글", false, null);
        String anonymous = comment(blocked, discussion, "익명 댓글", true, null);
        String anonymousReply = comment(blocked, discussion, "익명 답글", true, root);

        String missing = reply(viewer, discussion, UUID.randomUUID().toString(), 404);
        assertThat(reply(viewer, discussion, named, 404)).isEqualTo(missing).contains("comment_not_found");
        for (String visible : List.of(anonymous, anonymousReply, root)) {
            reply(viewer, discussion, visible, 201);
        }
    }

    /** 지워진 상위 댓글의 빈자리는 보이는 답글을 잇는 자리다. 남은 답글이 모두 차단으로 가려졌으면 빈자리도 없다. */
    @Test
    void aPlaceholderDisappearsForTheViewerWhoCannotSeeAnyOfItsReplies() throws Exception {
        String discussion = write(third, "{\"category_slug\":\"free\",\"body\":\"이야기해요\"}");
        String parent = comment(third, discussion, "지울 댓글", false, null);
        block(viewer, blocked);
        String hiddenReply = comment(blocked, discussion, "차단된 사람의 실명 답글", false, parent);
        jdbc.update("UPDATE community_comments SET status = 'deleted' WHERE id = ?", UUID.fromString(parent));

        assertThat(commentIds(viewer, discussion)).isEmpty();
        assertThat(commentIds(third, discussion)).containsExactly(parent, hiddenReply);

        String visibleReply = comment(third, discussion, "보이는 답글", false, hiddenReply);
        assertThat(commentIds(viewer, discussion)).containsExactly(parent, visibleReply);
    }

    /** 익명 글은 대사별 목록에서도 차단과 무관하게 누구에게나 똑같이 보인다. */
    @Test
    void anonymousPostsStayInTheLineListForEveryoneAfterABlock() throws Exception {
        UUID challenge = challenge();
        write(blocked, linePost(challenge));
        block(viewer, blocked);
        write(blocked, linePost(challenge));

        assertThat(postIds(viewer, "?challenge_id=" + challenge)).hasSize(2).isEqualTo(postIds(third, "?challenge_id=" + challenge));
    }

    /** 차단 상대의 모집 글은 마감 길에서도 없는 글과 같다. 보이는 남의 모집 글이면 403 이다. */
    @Test
    void closingARecruitmentHiddenByABlockAnswersLikeAMissingPost() throws Exception {
        String recruit = json(post("/v2/community/partner-recruitments"), blocked, """
                {"title":"같이 하실 분","body":"찾아요","roles":"상대역","time_slots":"저녁","practice_mode":"online"}""", 201)
                .path("id").stringValue(null);
        assertThat(perform(close(recruit), viewer, null).getStatus()).isEqualTo(403);
        block(blocked, viewer);

        MockHttpServletResponse hidden = perform(close(recruit), viewer, null);
        MockHttpServletResponse missing = perform(close(UUID.randomUUID().toString()), viewer, null);
        assertThat(hidden.getStatus()).isEqualTo(404);
        assertThat(hidden.getContentAsString()).isEqualTo(missing.getContentAsString());
    }

    /** 글 응답은 새 칸을 모두 함께 싣는다. 제목 없는 익명 대사 글에도 작성자는 없다. */
    @Test
    void aPostCarriesEveryNewFieldTogether() throws Exception {
        UUID challenge = challenge();
        String id = write(blocked, linePost(challenge));

        JsonNode detail = json(get("/v2/community/posts/" + id), viewer, null, 200);
        assertThat(detail.path("title").stringValue(null)).isEmpty();
        assertThat(detail.path("anonymous").booleanValue()).isTrue();
        assertThat(detail.path("author").path("id").isNull()).isTrue();
        assertThat(detail.path("challenge").path("id").stringValue(null)).isEqualTo(challenge.toString());
        for (String empty : List.of("feedback_request", "partner_recruitment")) {
            assertThat(detail.has(empty)).as(empty).isTrue();
            assertThat(detail.path(empty).isNull()).as(empty).isTrue();
        }
        assertThat(detail.toString()).doesNotContain(blocked.toString()).doesNotContain("차단된이");
    }

    /** 모집 글과 피드백 요청 글은 익명으로 쓸 수 없다. 익명 칸을 보내면 422 다. */
    @Test
    void recruitmentsAndFeedbackRequestsRejectTheAnonymousField() throws Exception {
        assertThat(perform(post("/v2/community/partner-recruitments"), viewer, """
                {"title":"같이 하실 분","body":"찾아요","roles":"상대역","time_slots":"저녁","practice_mode":"online","anonymous":true}""")
                .getStatus()).isEqualTo(422);
        assertThat(perform(post("/v2/community/feedback-requests"), viewer,
                "{\"video_id\":\"" + UUID.randomUUID() + "\",\"question\":\"어때요?\",\"anonymous\":true}")
                .getStatus()).isEqualTo(422);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_posts", Integer.class)).isZero();
    }

    /** 익명 댓글·답글의 알림은 이름 없이 오고, 차단해도 똑같이 온다. 실명 댓글의 알림은 차단하면 오지 않는다. */
    @Test
    void anonymousRepliesNotifyWithoutANameWhetherOrNotThereIsABlock() throws Exception {
        String post = write(viewer, "{\"category_slug\":\"free\",\"body\":\"이야기해요\",\"anonymous\":true}");
        String mine = comment(viewer, post, "내 댓글", false, null);
        comment(blocked, post, "익명 답글", true, mine);

        JsonNode inbox = json(get("/v2/me/notifications?include=community"), viewer, null, 200);
        JsonNode group = inbox.path("groups").get(0);
        assertThat(group.path("kind").stringValue(null)).isEqualTo("comment_replied");
        assertThat(group.path("actor_name").isNull()).isTrue();
        assertThat(group.path("comment_excerpt").stringValue(null)).isEqualTo("익명 답글");
        assertThat(inbox.toString()).doesNotContain("차단된이").doesNotContain(blocked.toString());

        block(viewer, blocked);
        comment(blocked, post, "차단 뒤 익명 댓글", true, null);
        comment(blocked, post, "차단 뒤 실명 댓글", false, null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id = ?", Integer.class, viewer)).isEqualTo(2);
        JsonNode after = json(get("/v2/me/notifications?include=community"), viewer, null, 200);
        assertThat(after.path("groups")).hasSize(2);
        assertThat(after.toString()).contains("차단 뒤 익명 댓글").doesNotContain("차단된이").doesNotContain(blocked.toString());
    }

    /** 알림의 글도 게시판과 같은 차단 조건으로 열린다: 익명 글은 차단과 무관하게 열리고 실명 글은 열리지 않는다. */
    @Test
    void aNotificationTargetFollowsTheSameBlockRuleAsTheBoard() throws Exception {
        String post = write(blocked, linePost(challenge()));
        String mine = comment(viewer, post, "내 댓글", false, null);
        comment(third, post, "내 댓글에 답글", false, mine);
        block(blocked, viewer);
        jdbc.update("UPDATE user_blocks SET created_at = created_at - interval '1 day'");

        assertThat(perform(get("/v2/community/posts/" + post), viewer, null).getStatus()).isEqualTo(200);
        JsonNode open = json(get("/v2/me/notifications?include=community"), viewer, null, 200).path("groups").get(0);
        assertThat(open.path("target_available").booleanValue()).isTrue();

        jdbc.update("UPDATE community_posts SET anonymous = FALSE");
        assertThat(perform(get("/v2/community/posts/" + post), viewer, null).getStatus()).isEqualTo(404);
        JsonNode closed = json(get("/v2/me/notifications?include=community"), viewer, null, 200).path("groups").get(0);
        assertThat(closed.path("target_available").booleanValue()).isFalse();
        assertThat(closed.path("comment_excerpt").isNull()).isTrue();
    }

    private static MockHttpServletRequestBuilder close(String postId) {
        return post("/v2/community/posts/" + postId + "/recruitment/close");
    }

    private static String linePost(UUID challenge) {
        return "{\"category_slug\":\"question\",\"body\":\"제목 없는 질문\",\"anonymous\":true,\"challenge_id\":\"" + challenge + "\"}";
    }

    private String write(UUID user, String body) throws Exception {
        return json(post("/v2/community/posts"), user, body, 201).path("id").stringValue(null);
    }

    private String comment(UUID user, String postId, String body, boolean anonymous, String parent) throws Exception {
        String target = parent == null ? "" : ",\"parent_comment_id\":\"" + parent + "\"";
        return json(post("/v2/community/posts/" + postId + "/comments"), user,
                "{\"body\":\"" + body + "\",\"anonymous\":" + anonymous + target + "}", 201).path("id").stringValue(null);
    }

    private String reply(UUID user, String postId, String parent, int status) throws Exception {
        MockHttpServletResponse response = perform(post("/v2/community/posts/" + postId + "/comments"), user,
                "{\"body\":\"답글\",\"parent_comment_id\":\"" + parent + "\"}");
        assertThat(response.getStatus()).isEqualTo(status);
        return response.getContentAsString();
    }

    private void block(UUID blocker, UUID target) throws Exception {
        assertThat(perform(post("/v2/community/blocks"), blocker, "{\"user_id\":\"" + target + "\"}").getStatus())
                .isEqualTo(204);
    }

    private List<String> commentIds(UUID user, String postId) throws Exception {
        return ids(json(get("/v2/community/posts/" + postId + "/comments"), user, null, 200).path("comments"));
    }

    private List<String> postIds(UUID user, String query) throws Exception {
        return ids(json(get("/v2/community/posts" + query), user, null, 200).path("posts"));
    }

    private static List<String> ids(JsonNode array) {
        List<String> result = new ArrayList<>();
        array.forEach(item -> result.add(item.path("id").stringValue(null)));
        return result;
    }

    private UUID challenge() {
        UUID id = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();
        jdbc.update("""
                INSERT INTO challenges(id,line,work,duration_days,origin,request_id,request_fingerprint,starts_at,ends_at,moderation)
                VALUES (?,'가지 마.','창작',7,'team',?,?,?,?,'visible')
                """, id, UUID.randomUUID(), "0".repeat(64), now.minusDays(1), now.plusDays(6));
        return id;
    }

    private UUID member(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id, email, status) VALUES (?, NULL, 'active')", id);
        AccountFixtures.passGate(jdbc, id);
        jdbc.update("UPDATE user_profiles SET name = ? WHERE user_id = ?", name, id);
        return id;
    }

    private JsonNode json(MockHttpServletRequestBuilder request, UUID user, String body, int status) throws Exception {
        MockHttpServletResponse response = perform(request, user, body);
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return mapper.readTree(response.getContentAsString());
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, UUID user, String body) throws Exception {
        request.header("Authorization", "Bearer " + jwt.issueAccessToken(user).value());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        response.setCharacterEncoding("UTF-8");
        return response;
    }
}
