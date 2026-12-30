package com.acttub.actingapi.community.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.community.community.app.CommunityService;
import com.acttub.actingapi.support.AccountFixtures;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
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

@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
class CommunityEndpointIT {
    private static final UUID VIEWER =
            UUID.fromString("00000000-0000-4000-8000-000000000401");
    private static final UUID OTHER =
            UUID.fromString("00000000-0000-4000-8000-000000000402");
    private static final UUID THIRD =
            UUID.fromString("00000000-0000-4000-8000-000000000403");
    private static final UUID FOURTH =
            UUID.fromString("00000000-0000-4000-8000-000000000404");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtService jwt;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    CommunityService community;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        insertUser(VIEWER, "viewer");
        insertUser(OTHER, "other");
        insertUser(THIRD, "third");
        insertUser(FOURTH, "fourth");
    }

    @Test
    void blockFilterHidesNamedContentButKeepsAnonymousPostsAndComments() throws Exception {
        UUID namedPost = insertPost(OTHER, false, at(1));
        UUID anonymousPost = insertPost(OTHER, true, at(2));
        UUID discussion = insertPost(THIRD, false, at(3));
        UUID namedComment = insertComment(discussion, OTHER, false, at(1));
        UUID anonymousComment = insertComment(discussion, OTHER, true, at(2));

        var blocked = mvc.perform(post("/v2/community/blocks")
                        .header("Authorization", bearer(VIEWER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"user_id\":\"" + OTHER + "\"}"))
                .andReturn().getResponse();
        assertThat(blocked.getStatus()).isEqualTo(204);

        JsonNode posts = json(mvc.perform(get("/v2/community/posts")
                        .header("Authorization", bearer(VIEWER))
                        .param("limit", "50"))
                .andReturn().getResponse().getContentAsString());
        List<String> postIds = values(posts.path("posts"), "id");
        assertThat(postIds).contains(anonymousPost.toString(), discussion.toString());
        assertThat(postIds).doesNotContain(namedPost.toString());

        JsonNode comments = json(mvc.perform(get(
                        "/v2/community/posts/{post_id}/comments", discussion)
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getContentAsString());
        assertThat(values(comments.path("comments"), "id"))
                .containsExactly(anonymousComment.toString())
                .doesNotContain(namedComment.toString());

        assertThat(mvc.perform(get("/v2/community/posts/{post_id}", namedPost)
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(get("/v2/community/posts/{post_id}", anonymousPost)
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getStatus()).isEqualTo(200);

        // 게시판은 회원 전용이다. 인증이 선택이던 옛 규칙은 없다.
        assertThat(mvc.perform(get("/v2/community/posts").param("limit", "50"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);

        assertPostValidationContract();
    }

    @Test
    void detailReturnsTheViewCountBeforeItsSeparateAtomicIncrement() throws Exception {
        UUID postId = insertPost(OTHER, false, at(1));
        jdbc.update("UPDATE community_posts SET view_count = 7 WHERE id = ?", postId);

        JsonNode first = json(mvc.perform(get("/v2/community/posts/{post_id}", postId)
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getContentAsString());
        assertThat(LenientJson.intValue(first.path("view_count"))).isEqualTo(7);
        assertThat(viewCount(postId)).isEqualTo(8);

        JsonNode second = json(mvc.perform(get("/v2/community/posts/{post_id}", postId)
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getContentAsString());
        assertThat(LenientJson.intValue(second.path("view_count"))).isEqualTo(8);
        assertThat(viewCount(postId)).isEqualTo(9);

        mvc.perform(get("/v2/community/posts/{post_id}", postId)
                .header("Authorization", bearer(OTHER)));
        assertThat(viewCount(postId)).isEqualTo(9);
    }

    @Test
    void postCursorIsDescendingAndCommentCursorIsAscending() throws Exception {
        UUID oldest = insertPost(VIEWER, false, at(1));
        UUID middle = insertPost(VIEWER, false, at(2));
        UUID newest = insertPost(VIEWER, false, at(3));

        JsonNode firstPosts = json(mvc.perform(get("/v2/community/posts").header("Authorization", bearer(OTHER)).param("limit", "2"))
                .andReturn().getResponse().getContentAsString());
        assertThat(values(firstPosts.path("posts"), "id"))
                .containsExactly(newest.toString(), middle.toString());
        JsonNode lastPosts = json(mvc.perform(get("/v2/community/posts")
                        .header("Authorization", bearer(OTHER))
                        .param("limit", "2")
                        .param("cursor", firstPosts.path("next_cursor").stringValue(null)))
                .andReturn().getResponse().getContentAsString());
        assertThat(values(lastPosts.path("posts"), "id")).containsExactly(oldest.toString());
        assertThat(lastPosts.path("next_cursor").isNull()).isTrue();

        UUID first = insertComment(oldest, OTHER, false, at(4));
        UUID second = insertComment(oldest, THIRD, false, at(5));
        UUID third = insertComment(oldest, FOURTH, false, at(6));
        JsonNode firstComments = json(mvc.perform(get(
                        "/v2/community/posts/{post_id}/comments", oldest)
                        .header("Authorization", bearer(OTHER))
                        .param("limit", "2"))
                .andReturn().getResponse().getContentAsString());
        assertThat(values(firstComments.path("comments"), "id"))
                .containsExactly(first.toString(), second.toString());
        JsonNode lastComments = json(mvc.perform(get(
                        "/v2/community/posts/{post_id}/comments", oldest)
                        .header("Authorization", bearer(OTHER))
                        .param("limit", "2")
                        .param("cursor", firstComments.path("next_cursor").stringValue(null)))
                .andReturn().getResponse().getContentAsString());
        assertThat(values(lastComments.path("comments"), "id"))
                .containsExactly(third.toString());
        assertThat(lastComments.path("next_cursor").isNull()).isTrue();
    }

    @Test
    void concurrentCommentCreationKeepsThePostCountAtomic() throws Exception {
        UUID postId = insertPost(VIEWER, false, at(1));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<UUID> first = executor.submit(() -> createAfterLatch(postId, OTHER, ready, start));
            Future<UUID> second = executor.submit(() -> createAfterLatch(postId, THIRD, ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            assertThat(List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS)))
                    .doesNotHaveDuplicates();
            assertThat(jdbc.queryForObject(
                    "SELECT comment_count FROM community_posts WHERE id = ?",
                    Integer.class,
                    postId)).isEqualTo(2);
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM community_comments WHERE post_id = ?",
                    Integer.class,
                    postId)).isEqualTo(2);
        } finally {
            start.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void simultaneousLikesByDifferentUsersAreBothCounted() throws Exception {
        UUID postId = insertPost(VIEWER, false, at(1));

        assertThat(overlappingLikes(postId,
                () -> changeLike(postId, OTHER, true),
                () -> changeLike(postId, THIRD, true)))
                .containsExactlyInAnyOrder(1, 2);

        assertLikeState(postId, OTHER, 2, true);
        assertLikeState(postId, THIRD, 2, true);
    }

    @Test
    void overlappingLikeAndUnlikeKeepTheRemainingUsersLike() throws Exception {
        UUID postId = insertPost(VIEWER, false, at(1));
        assertThat(changeLike(postId, OTHER, true)).isEqualTo(1);

        assertThat(overlappingLikes(postId,
                () -> changeLike(postId, THIRD, true),
                () -> changeLike(postId, OTHER, false)))
                .containsExactly(2, 1);
        assertLikeState(postId, OTHER, 1, false);
        assertLikeState(postId, THIRD, 1, true);

        assertThat(overlappingLikes(postId,
                () -> changeLike(postId, THIRD, false),
                () -> changeLike(postId, OTHER, true)))
                .containsExactly(0, 1);
        assertLikeState(postId, OTHER, 1, true);
        assertLikeState(postId, THIRD, 1, false);
    }

    @Test
    void duplicateLikeResynchronizesInsteadOfIncrementingTheCachedCount() throws Exception {
        UUID postId = insertPost(VIEWER, false, at(1));
        jdbc.update("UPDATE community_posts SET like_count = 41 WHERE id = ?", postId);

        assertThat(changeLike(postId, OTHER, true)).isEqualTo(1);
        jdbc.update("UPDATE community_posts SET like_count = 41 WHERE id = ?", postId);
        assertThat(overlappingLikes(postId,
                () -> changeLike(postId, OTHER, true),
                () -> changeLike(postId, OTHER, true))).containsExactly(1, 1);
        assertLikeState(postId, OTHER, 1, true);

        assertThat(changeLike(postId, THIRD, true)).isEqualTo(2);
        assertThat(overlappingLikes(postId,
                () -> changeLike(postId, OTHER, false),
                () -> changeLike(postId, OTHER, false))).containsExactly(1, 1);
        assertLikeState(postId, OTHER, 1, false);
        assertLikeState(postId, THIRD, 1, true);

        jdbc.update("UPDATE community_posts SET like_count = 41 WHERE id = ?", postId);
        assertThat(changeLike(postId, OTHER, false)).isEqualTo(1);
        assertLikeState(postId, OTHER, 1, false);
        assertThat(changeLike(postId, THIRD, false)).isZero();
        assertThat(changeLike(postId, THIRD, false)).isZero();
        assertLikeState(postId, THIRD, 0, false);
    }

    private List<Integer> overlappingLikes(
            UUID postId, Callable<Integer> firstRequest, Callable<Integer> secondRequest)
            throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (var connection = jdbc.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try {
                // FK checks may proceed, but both HTTP requests must overlap before release.
                // SQL only controls timing; responses and subsequent HTTP reads decide correctness.
                try (var lock = connection.prepareStatement(
                        "SELECT id FROM community_posts WHERE id = ? FOR NO KEY UPDATE")) {
                    lock.setObject(1, postId);
                    lock.executeQuery().close();
                }
                Future<Integer> first = executor.submit(firstRequest);
                awaitBlockedPostRequests(1);
                Future<Integer> second = executor.submit(secondRequest);
                awaitBlockedPostRequests(2);
                connection.rollback();
                return List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            } finally {
                connection.rollback();
            }
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void likesAndUnlikesRejectMissingHiddenAndDeletedPostsWithoutChangingLikes() throws Exception {
        UUID postId = insertPost(VIEWER, false, at(1));
        assertThat(changeLike(postId, OTHER, true)).isEqualTo(1);

        for (String status : List.of("hidden", "deleted")) {
            jdbc.update("UPDATE community_posts SET status = ? WHERE id = ?", status, postId);
            assertLikeNotFound(postId, THIRD, true);
            assertLikeNotFound(postId, OTHER, false);
            var detail = mvc.perform(get("/v2/community/posts/{post_id}", postId).header("Authorization", bearer(THIRD)))
                    .andReturn().getResponse();
            assertThat(detail.getStatus()).isEqualTo(404);
            assertThat(json(detail.getContentAsString()).path("detail").stringValue(null))
                    .isEqualTo("post_not_found");

            jdbc.update("UPDATE community_posts SET status = 'visible' WHERE id = ?", postId);
            assertLikeState(postId, OTHER, 1, true);
            assertLikeState(postId, THIRD, 1, false);
        }
        UUID missing = UUID.randomUUID();
        assertLikeNotFound(missing, OTHER, true);
        assertLikeNotFound(missing, OTHER, false);
    }

    private void assertLikeNotFound(UUID postId, UUID userId, boolean like) throws Exception {
        var response = requestLike(postId, userId, like);
        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(json(response.getContentAsString()).path("detail").stringValue(null))
                .isEqualTo("post_not_found");
    }

    private void awaitBlockedPostRequests(int count) {
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(jdbc.queryForObject("""
                        SELECT COUNT(*) FROM pg_stat_activity
                        WHERE datname = current_database() AND pid <> pg_backend_pid()
                          AND wait_event_type = 'Lock' AND query ILIKE '%community_posts%'
                        """, Integer.class)).isEqualTo(count));
    }

    private int changeLike(UUID postId, UUID userId, boolean like) throws Exception {
        var response = requestLike(postId, userId, like);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(json(response.getContentAsString()).path("liked_by_me").booleanValue(false))
                .isEqualTo(like);
        return LenientJson.intValue(json(response.getContentAsString()).path("like_count"));
    }

    private MockHttpServletResponse requestLike(UUID postId, UUID userId, boolean like)
            throws Exception {
        var request = like
                ? post("/v2/community/posts/{post_id}/likes", postId)
                : delete("/v2/community/posts/{post_id}/likes", postId);
        return mvc.perform(request.header("Authorization", bearer(userId)))
                .andReturn().getResponse();
    }

    private void assertLikeState(UUID postId, UUID viewerId, int count, boolean liked)
            throws Exception {
        var response = mvc.perform(get("/v2/community/posts/{post_id}", postId)
                        .header("Authorization", bearer(viewerId)))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode detail = json(response.getContentAsString());
        assertThat(LenientJson.intValue(detail.path("like_count"))).isEqualTo(count);
        assertThat(detail.path("liked_by_me").booleanValue(false)).isEqualTo(liked);

        var listResponse = mvc.perform(get("/v2/community/posts")
                        .header("Authorization", bearer(viewerId)))
                .andReturn().getResponse();
        assertThat(listResponse.getStatus()).isEqualTo(200);
        JsonNode posts = json(listResponse.getContentAsString()).path("posts");
        assertThat(posts).hasSize(1);
        assertThat(posts.get(0).path("id").stringValue(null)).isEqualTo(postId.toString());
        assertThat(LenientJson.intValue(posts.get(0).path("like_count"))).isEqualTo(count);
        assertThat(posts.get(0).path("liked_by_me").booleanValue(false)).isEqualTo(liked);
    }

    @Test
    void anonymousPostAuthorKeepsTheWriterAliasOnTheirAnonymousComment() throws Exception {
        var postResponse = mvc.perform(post("/v2/community/posts")
                        .header("Authorization", bearer(VIEWER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"category_slug":"free","title":"익명 글",
                                 "body":"익명 본문","anonymous":true}
                                """))
                .andReturn().getResponse();
        assertThat(postResponse.getStatus()).isEqualTo(201);
        JsonNode createdPost = json(postResponse.getContentAsString());
        assertThat(createdPost.path("anonymous").booleanValue(false)).isTrue();
        assertThat(createdPost.path("author").path("alias").stringValue(null)).isEqualTo("익명");

        UUID postId = UUID.fromString(createdPost.path("id").stringValue(null));
        var commentResponse = mvc.perform(post(
                        "/v2/community/posts/{post_id}/comments", postId)
                        .header("Authorization", bearer(VIEWER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"글쓴이 댓글\",\"anonymous\":true}"))
                .andReturn().getResponse();
        assertThat(commentResponse.getStatus()).isEqualTo(201);
        JsonNode createdComment = json(commentResponse.getContentAsString());
        assertThat(createdComment.path("anonymous").booleanValue(false)).isTrue();
        assertThat(createdComment.path("author").path("alias").stringValue(null))
                .isEqualTo("글쓴이");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM community_anonymous_aliases
                WHERE post_id = ?
                """, Integer.class, postId)).isZero();
    }

    @Test
    void anonymousAliasesStayStablePerPostAndNeverExposeIdentity() throws Exception {
        UUID postA = createPostAs(VIEWER, true);
        UUID postB = createPostAs(OTHER, true);

        // postA: OTHER 익명 두 번 -> 같은 번호, THIRD 익명 -> 다음 번호, 글쓴이 익명 -> 글쓴이, OTHER 실명 -> 실명
        JsonNode first = commentAs(OTHER, postA, true);
        JsonNode second = commentAs(OTHER, postA, true);
        JsonNode third = commentAs(THIRD, postA, true);
        JsonNode writer = commentAs(VIEWER, postA, true);
        JsonNode named = commentAs(FOURTH, postA, false);
        // postB: 같은 OTHER 가 다른 글에서는 글쓴이, THIRD 는 새 글에서 1번부터
        JsonNode otherOwn = commentAs(OTHER, postB, true);
        JsonNode thirdOnB = commentAs(THIRD, postB, true);

        assertThat(alias(first)).isEqualTo("익명1");
        assertThat(alias(second)).isEqualTo("익명1");
        assertThat(alias(third)).isEqualTo("익명2");
        assertThat(alias(writer)).isEqualTo("글쓴이");
        assertThat(named.path("author").path("nickname").stringValue(null)).isEqualTo("fourth");
        assertThat(alias(otherOwn)).isEqualTo("글쓴이");
        assertThat(alias(thirdOnB)).isEqualTo("익명1");

        // 다시 조회해도 같은 이름이고, 다른 회원에게 보내는 어떤 응답에도 익명 작성자의 id·이름이 없다
        String listBody = mvc.perform(get("/v2/community/posts").header("Authorization", bearer(FOURTH))
                        .param("limit", "50"))
                .andReturn().getResponse().getContentAsString();
        String detailBody = mvc.perform(get("/v2/community/posts/{post_id}", postA)
                        .header("Authorization", bearer(FOURTH)))
                .andReturn().getResponse().getContentAsString();
        String commentsBody = mvc.perform(get("/v2/community/posts/{post_id}/comments", postA)
                        .header("Authorization", bearer(FOURTH)))
                .andReturn().getResponse().getContentAsString();
        JsonNode comments = json(commentsBody).path("comments");
        assertThat(comments).hasSize(5);
        assertThat(List.of(alias(comments.get(0)), alias(comments.get(1)), alias(comments.get(2)),
                alias(comments.get(3)))).containsExactly("익명1", "익명1", "익명2", "글쓴이");
        for (JsonNode item : json(listBody).path("posts")) {
            assertThat(item.path("author").path("id").isNull() || item.path("author").path("id").isMissingNode()).isTrue();
        }
        for (UUID hidden : List.of(VIEWER, OTHER, THIRD)) {
            assertThat(listBody).doesNotContain(hidden.toString());
            assertThat(detailBody).doesNotContain(hidden.toString());
        }
        for (String body : List.of(detailBody)) {
            assertThat(body).doesNotContain("viewer").doesNotContain("\"other\"");
        }
        JsonNode anonymousOnly = json(commentsBody).path("comments");
        for (int i = 0; i < 4; i++) {
            JsonNode author = anonymousOnly.get(i).path("author");
            assertThat(author.path("id").isNull() || author.path("id").isMissingNode()).isTrue();
            assertThat(author.path("nickname").isNull() || author.path("nickname").isMissingNode()).isTrue();
            assertThat(anonymousOnly.get(i).toString()).doesNotContain(OTHER.toString())
                    .doesNotContain(THIRD.toString()).doesNotContain(VIEWER.toString());
        }
    }

    private UUID createPostAs(UUID user, boolean anonymous) throws Exception {
        var res = mvc.perform(post("/v2/community/posts")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category_slug\":\"free\",\"title\":\"제목\",\"body\":\"본문\",\"anonymous\":"
                                + anonymous + "}"))
                .andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(201);
        return UUID.fromString(json(res.getContentAsString()).path("id").stringValue(null));
    }

    private JsonNode commentAs(UUID user, UUID postId, boolean anonymous) throws Exception {
        var res = mvc.perform(post("/v2/community/posts/{post_id}/comments", postId)
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"댓글\",\"anonymous\":" + anonymous + "}"))
                .andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(201);
        return json(res.getContentAsString());
    }

    private static String alias(JsonNode comment) {
        return comment.path("author").path("alias").stringValue(null);
    }

    @Test
    void reportKeepsItsReasonAndDetail() throws Exception {
        UUID postId = insertPost(OTHER, false, at(1));

        var response = mvc.perform(post("/v2/community/reports")
                        .header("Authorization", bearer(VIEWER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"target_type":"post","target_id":"%s",
                                 "reason":"other","detail":"직접 적은 신고 근거"}
                                """.formatted(postId)))
                .andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForMap("""
                SELECT target_type, reason, detail, status
                FROM community_reports
                WHERE reporter_id = ? AND target_id = ?
                """, VIEWER, postId))
                .containsEntry("target_type", "post")
                .containsEntry("reason", "other")
                .containsEntry("detail", "직접 적은 신고 근거")
                .containsEntry("status", "pending");
    }

    @Test
    void postMutationsAdvanceUpdatedAtWithoutChangingCreatedAt() throws Exception {
        UUID updatedPost = insertPost(VIEWER, false, at(1));
        UUID deletedPost = insertPost(VIEWER, false, at(2));

        var updateResponse = mvc.perform(patch("/v2/community/posts/{post_id}", updatedPost)
                        .header("Authorization", bearer(VIEWER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"바뀐 제목\",\"body\":\"바뀐 본문\"}"))
                .andReturn().getResponse();
        assertThat(updateResponse.getStatus()).isEqualTo(200);
        assertThat(OffsetDateTime.parse(json(updateResponse.getContentAsString())
                .path("updated_at").stringValue(null))).isAfter(at(1));

        var deleteResponse = mvc.perform(delete("/v2/community/posts/{post_id}", deletedPost)
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse();
        assertThat(deleteResponse.getStatus()).isEqualTo(204);

        assertStoredTimes(updatedPost, "community_posts", at(1), "visible");
        assertStoredTimes(deletedPost, "community_posts", at(2), "deleted");
    }

    @Test
    void commentDeletionAdvancesUpdatedAtWithoutChangingCreatedAt() throws Exception {
        UUID postId = insertPost(VIEWER, false, at(1));
        UUID deletedComment = insertComment(postId, VIEWER, false, at(3));

        var deleteResponse = mvc.perform(delete(
                        "/v2/community/comments/{comment_id}", deletedComment)
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse();
        assertThat(deleteResponse.getStatus()).isEqualTo(204);

        assertStoredTimes(deletedComment, "community_comments", at(3), "deleted");
    }

    @Test
    void titleIsOptionalAndBlankTitleIsStoredAsEmptyString() throws Exception {
        for (String titleJson : new String[] {"", ",\"title\":\"\"", ",\"title\":\"   \""}) {
            var created = mvc.perform(post("/v2/community/posts")
                            .header("Authorization", bearer(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"category_slug\":\"free\",\"body\":\"한 줄 질문\"" + titleJson + "}"))
                    .andReturn().getResponse();
            assertThat(created.getStatus()).isEqualTo(201);
            var node = mapper.readTree(created.getContentAsString());
            assertThat(node.path("title").isString()).isTrue();
            assertThat(node.path("title").stringValue("x")).isEmpty();
            assertThat(node.path("body").stringValue("")).isEqualTo("한 줄 질문");
        }
        var blankBody = mvc.perform(post("/v2/community/posts")
                        .header("Authorization", bearer(VIEWER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category_slug\":\"free\",\"title\":\"제목\",\"body\":\"   \"}"))
                .andReturn().getResponse();
        assertThat(blankBody.getStatus()).isEqualTo(422);

        var created = mvc.perform(post("/v2/community/posts")
                        .header("Authorization", bearer(VIEWER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category_slug\":\"free\",\"body\":\"제목 없는 글\"}"))
                .andReturn().getResponse();
        String id = mapper.readTree(created.getContentAsString()).path("id").stringValue("");

        // 제목 추가 → 제거 → 본문만 수정(제목 없이)
        for (String[] step : new String[][] {{"{\"title\":\"새 제목\",\"body\":\"본문\"}", "새 제목"},
                {"{\"title\":\"  \",\"body\":\"본문2\"}", ""}, {"{\"body\":\"본문3\"}", ""}}) {
            var updated = mvc.perform(patch("/v2/community/posts/{id}", id)
                            .header("Authorization", bearer(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(step[0]))
                    .andReturn().getResponse();
            assertThat(updated.getStatus()).isEqualTo(200);
            assertThat(mapper.readTree(updated.getContentAsString()).path("title").stringValue("x")).isEqualTo(step[1]);
        }
        var detail = mvc.perform(get("/v2/community/posts/{id}", id).header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse();
        assertThat(mapper.readTree(detail.getContentAsString()).path("title").stringValue("x")).isEmpty();
    }

    private void assertPostValidationContract() throws Exception {
        assertPostValidation(
                "{\"category_slug\":\"free\",\"title\":\"\",\"body\":\"\",\"anonymous\":false}",
                """
                {"detail":[
                  {"type":"string_too_short","loc":["body","body"],
                   "msg":"String should have at least 1 character","input":"",
                   "ctx":{"min_length":1}}
                ]}
                """);
        assertPostValidation(
                "{\"category_slug\":\"free\",\"title\":1,\"body\":2,\"anonymous\":false}",
                """
                {"detail":[
                  {"type":"string_type","loc":["body","title"],
                   "msg":"Input should be a valid string","input":1},
                  {"type":"string_type","loc":["body","body"],
                   "msg":"Input should be a valid string","input":2}
                ]}
                """);
        assertPostValidation(
                "{\"category_slug\":\"free\",\"title\":\"제목\",\"body\":\"본문\",\"anonymous\":null}",
                """
                {"detail":[{"type":"bool_type","loc":["body","anonymous"],
                  "msg":"Input should be a valid boolean","input":null}]}
                """);
        assertPostValidation(
                "{\"category_slug\":\"free\",\"title\":null,\"body\":\"본문\"}",
                """
                {"detail":[{"type":"string_type","loc":["body","title"],
                  "msg":"Input should be a valid string","input":null}]}
                """);

        var omitted = mvc.perform(post("/v2/community/posts")
                        .header("Authorization", bearer(VIEWER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category_slug\":\"free\",\"title\":\"제목\",\"body\":\"본문\"}"))
                .andReturn().getResponse();
        assertThat(omitted.getStatus()).isEqualTo(201);
        assertThat(mapper.readTree(omitted.getContentAsString()).path("anonymous").booleanValue(false))
                .isFalse();
    }

    private void assertPostValidation(String request, String expected) throws Exception {
        var response = mvc.perform(post("/v2/community/posts")
                        .header("Authorization", bearer(VIEWER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(422);
        assertThat(mapper.readTree(response.getContentAsString()))
                .isEqualTo(mapper.readTree(expected));
    }

    private UUID createAfterLatch(
            UUID postId,
            UUID authorId,
            CountDownLatch ready,
            CountDownLatch start) throws Exception {
        ready.countDown();
        assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
        return community.createComment(postId, authorId, "동시 댓글", false, null).id();
    }

    // ── SOMA-873: 되살린 게시판 ────────────────────────────────────────────

    /** 분류 넷이 이 순서로 오고, 옛 분류의 id 는 이름만 바뀌어 남는다. */
    @Test
    void categoriesAreTheFourBoardsInOrderAndKeepTheOldIds() throws Exception {
        JsonNode categories = json(mvc.perform(get("/v2/community/categories")
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getContentAsString()).path("categories");
        assertThat(values(categories, "slug")).containsExactly("free", "question", "promo");
        assertThat(values(categories, "name")).containsExactly("자유", "질문", "홍보");
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM community_categories WHERE slug IN ('admission','info')", Long.class)).isZero();
    }

    /**
     * 글·댓글의 작성자 이름은 프로필의 공개 이름이고(익명 별칭이 아니다), 보는 사람에 따라 {@code is_mine} 이 갈린다.
     * 앱이 anonymous 를 보내지 않으면 실명 글이다.
     */
    @Test
    void postsAndCommentsCarryTheProfileNameAndTheMineFlag() throws Exception {
        var created = mvc.perform(post("/v2/community/posts")
                        .header("Authorization", bearer(VIEWER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"category_slug":"promo","title":"상대역 구해요","body":"주말에 같이 맞춰 봐요"}
                                """))
                .andReturn().getResponse();
        assertThat(created.getStatus()).isEqualTo(201);
        JsonNode mine = json(created.getContentAsString());
        assertThat(LenientJson.asBoolean(mine.path("anonymous"))).isFalse();
        assertThat(LenientJson.asText(mine.path("author_name"))).isEqualTo("viewer");
        assertThat(LenientJson.asText(mine.path("author").path("nickname"))).isEqualTo("viewer");
        assertThat(LenientJson.asText(mine.path("author").path("id"))).isEqualTo(VIEWER.toString());
        assertThat(LenientJson.asBoolean(mine.path("is_mine"))).isTrue();
        assertThat(LenientJson.asBoolean(mine.path("mine"))).isTrue();
        assertThat(LenientJson.asText(mine.path("status"))).isEqualTo("visible");
        assertThat(LenientJson.asText(mine.path("category_slug"))).isEqualTo("promo");
        assertThat(LenientJson.asText(mine.path("category_name"))).isEqualTo("홍보");
        String postId = LenientJson.asText(mine.path("id"));

        JsonNode seen = json(mvc.perform(get("/v2/community/posts/{post_id}", postId)
                        .header("Authorization", bearer(OTHER)))
                .andReturn().getResponse().getContentAsString());
        assertThat(LenientJson.asText(seen.path("author_name"))).isEqualTo("viewer");
        assertThat(LenientJson.asBoolean(seen.path("is_mine"))).isFalse();

        var comment = mvc.perform(post("/v2/community/posts/{post_id}/comments", postId)
                        .header("Authorization", bearer(OTHER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"저 할래요\"}"))
                .andReturn().getResponse();
        assertThat(comment.getStatus()).isEqualTo(201);
        JsonNode written = json(comment.getContentAsString());
        assertThat(LenientJson.asText(written.path("author_name"))).isEqualTo("other");
        assertThat(LenientJson.asBoolean(written.path("is_mine"))).isTrue();
        assertThat(LenientJson.asText(written.path("status"))).isEqualTo("visible");

        JsonNode listed = json(mvc.perform(get("/v2/community/posts/{post_id}/comments", postId)
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getContentAsString()).path("comments");
        assertThat(LenientJson.asText(listed.get(0).path("author_name"))).isEqualTo("other");
        assertThat(LenientJson.asBoolean(listed.get(0).path("is_mine"))).isFalse();

        jdbc.update("UPDATE users SET status = 'deactivated' WHERE id = ?", OTHER);
        JsonNode afterWithdrawal = json(mvc.perform(get("/v2/community/posts/{post_id}/comments", postId)
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getContentAsString()).path("comments");
        assertThat(LenientJson.asText(afterWithdrawal.get(0).path("author_name"))).isEqualTo("탈퇴한 사용자");
    }

    /**
     * 서로 다른 세 사람이 신고하면 글이 가려진다. 남에게는 목록·상세 어디에도 없고, 글쓴이는 {@code status: hidden}
     * 으로 계속 본다. 운영이 가린 댓글도 같다. 신고 사유는 챌린지와 같은 값을 받는다.
     */
    @Test
    void reportsFromThreePeopleHideContentFromOthersButNotFromItsAuthor() throws Exception {
        UUID reported = insertPost(OTHER, false, at(1));
        UUID moderated = insertComment(reported, OTHER, false, at(2));
        jdbc.update("UPDATE community_comments SET status = 'hidden' WHERE id = ?", moderated);

        report(VIEWER, reported, "inappropriate");
        report(THIRD, reported, "copyright");
        assertThat(postStatus(reported)).isEqualTo("visible");
        report(FOURTH, reported, "spam");
        assertThat(postStatus(reported)).isEqualTo("hidden");

        assertThat(values(json(mvc.perform(get("/v2/community/posts").header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getContentAsString()).path("posts"), "id"))
                .doesNotContain(reported.toString());
        assertThat(mvc.perform(get("/v2/community/posts/{post_id}", reported)
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getStatus()).isEqualTo(404);

        JsonNode own = json(mvc.perform(get("/v2/community/posts").header("Authorization", bearer(OTHER)))
                .andReturn().getResponse().getContentAsString()).path("posts");
        assertThat(values(own, "id")).containsExactly(reported.toString());
        assertThat(LenientJson.asText(own.get(0).path("status"))).isEqualTo("hidden");
        assertThat(LenientJson.asText(json(mvc.perform(get("/v2/community/posts/{post_id}", reported)
                        .header("Authorization", bearer(OTHER)))
                .andReturn().getResponse().getContentAsString()).path("status"))).isEqualTo("hidden");
        JsonNode ownComments = json(mvc.perform(get("/v2/community/posts/{post_id}/comments", reported)
                        .header("Authorization", bearer(OTHER)))
                .andReturn().getResponse().getContentAsString()).path("comments");
        assertThat(values(ownComments, "id")).containsExactly(moderated.toString());
        assertThat(LenientJson.asText(ownComments.get(0).path("status"))).isEqualTo("hidden");

        // 가려진 글에는 댓글을 달 수 없다(글쓴이도).
        assertThat(mvc.perform(post("/v2/community/posts/{post_id}/comments", reported)
                        .header("Authorization", bearer(OTHER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"댓글\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    /** 챌린지에서 건 차단(user_blocks)도 게시판에 그대로 통하고, 어느 쪽이 걸었든 서로의 글이 안 보인다. */
    @Test
    void personBlocksFromTheChallengeHideNamedPostsBothWays() throws Exception {
        UUID othersPost = insertPost(OTHER, false, at(1));
        UUID viewersPost = insertPost(VIEWER, false, at(2));
        jdbc.update("INSERT INTO user_blocks(id, blocker_id, blocked_id) VALUES (?, ?, ?)",
                UUID.randomUUID(), OTHER, VIEWER);

        assertThat(values(json(mvc.perform(get("/v2/community/posts").header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getContentAsString()).path("posts"), "id"))
                .containsExactly(viewersPost.toString());
        assertThat(values(json(mvc.perform(get("/v2/community/posts").header("Authorization", bearer(OTHER)))
                .andReturn().getResponse().getContentAsString()).path("posts"), "id"))
                .containsExactly(othersPost.toString());
    }

    /** 익명 글·댓글은 차단 시각 뒤의 것만 양쪽에서 가린다. 차단 시각까지의 것은 남겨 차단으로 글쓴이를 알아낼 수 없다. */
    @Test
    void anonymousContentWrittenAfterTheBlockIsHiddenBothWaysUntilUnblocked() throws Exception {
        for (UUID blocker : List.of(VIEWER, OTHER)) {
            jdbc.update("DELETE FROM user_blocks");
            jdbc.execute("TRUNCATE TABLE community_posts CASCADE");
            UUID named = insertPost(OTHER, false, at(1));
            UUID before = insertPost(OTHER, true, at(9));
            UUID atBlock = insertPost(OTHER, true, at(10));
            UUID after = insertPost(OTHER, true, at(11));
            UUID discussion = insertPost(THIRD, false, at(1));
            UUID commentBefore = insertComment(discussion, OTHER, true, at(9));
            UUID commentAfter = insertCommentKeepingAlias(discussion, OTHER, at(11));
            insertBlock(blocker, blocker.equals(VIEWER) ? OTHER : VIEWER, at(10));

            assertThat(postIds(VIEWER)).containsExactlyInAnyOrder(
                    before.toString(), atBlock.toString(), discussion.toString());
            assertThat(postIds(THIRD)).hasSize(5);
            assertThat(commentIds(VIEWER, discussion)).containsExactly(commentBefore.toString());
            assertThat(commentIds(THIRD, discussion))
                    .containsExactly(commentBefore.toString(), commentAfter.toString());
            assertThat(detailStatus(VIEWER, before)).isEqualTo(200);
            assertThat(detailStatus(VIEWER, after)).isEqualTo(404);
            assertThat(detailStatus(VIEWER, named)).isEqualTo(404);

            assertThat(mvc.perform(delete("/v2/me/blocks/{id}", blocker.equals(VIEWER) ? OTHER : VIEWER)
                            .header("Authorization", bearer(blocker)))
                    .andReturn().getResponse().getStatus()).isEqualTo(200);
            assertThat(postIds(VIEWER)).hasSize(5).contains(after.toString(), named.toString());
            assertThat(commentIds(VIEWER, discussion))
                    .containsExactly(commentBefore.toString(), commentAfter.toString());
        }
    }

    @Test
    void mutualBlocksHideAnonymousPostsFromTheEarlierBlockTime() throws Exception {
        UUID before = insertPost(OTHER, true, at(9));
        UUID between = insertPost(OTHER, true, at(15));
        UUID mine = insertPost(VIEWER, true, at(15));
        insertBlock(OTHER, VIEWER, at(10));
        insertBlock(VIEWER, OTHER, at(20));

        assertThat(postIds(VIEWER)).containsExactlyInAnyOrder(before.toString(), mine.toString());
        assertThat(postIds(OTHER)).containsExactlyInAnyOrder(before.toString(), between.toString());
    }

    /** 0.1.0 전 차단은 그때처럼 차단한 쪽에서만 가리고, 익명은 같은 시각 기준을 따른다. */
    @Test
    void legacyBlocksHideLaterAnonymousPostsOnlyFromTheBlocker() throws Exception {
        UUID before = insertPost(OTHER, true, at(9));
        UUID after = insertPost(OTHER, true, at(11));
        UUID mine = insertPost(VIEWER, true, at(11));
        jdbc.update("INSERT INTO community_blocks(id, blocker_id, blocked_id, created_at) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), VIEWER, OTHER, at(10));

        assertThat(postIds(VIEWER)).containsExactlyInAnyOrder(before.toString(), mine.toString());
        assertThat(postIds(OTHER)).containsExactlyInAnyOrder(before.toString(), after.toString(), mine.toString());
    }

    /** 실제 API 로 차단하고 쓴 순서대로 갈린다(차단 시각은 서버 시계, 글 시각은 DB 시계다). */
    @Test
    void postsWrittenThroughTheApiAfterBlockingAreHidden() throws Exception {
        UUID before = createPostAs(OTHER, true);
        assertThat(mvc.perform(post("/v2/community/blocks")
                        .header("Authorization", bearer(VIEWER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"user_id\":\"" + OTHER + "\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(204);
        UUID after = createPostAs(OTHER, true);

        assertThat(postIds(VIEWER)).containsExactly(before.toString());
        assertThat(postIds(THIRD)).containsExactly(after.toString(), before.toString());
    }

    /** 차단으로 보이지 않는 글·댓글은 어느 길로 불러도 없는 것과 똑같이 답한다. 다르면 차단 상대의 글임을 안다. */
    @Test
    void contentHiddenByABlockAnswersLikeMissingContentEverywhere() throws Exception {
        UUID discussion = insertPost(THIRD, false, at(1));
        UUID anonymousPost = insertPost(OTHER, true, at(11));
        UUID namedPost = insertPost(OTHER, false, at(1));
        UUID anonymousComment = insertComment(discussion, OTHER, true, at(11));
        UUID commentOnHiddenPost = insertComment(anonymousPost, THIRD, false, at(12));
        UUID earlierPost = insertPost(OTHER, true, at(9));
        insertBlock(OTHER, VIEWER, at(10));
        UUID missing = UUID.randomUUID();

        for (UUID hidden : List.of(anonymousPost, namedPost)) {
            for (Function<UUID, MockHttpServletRequestBuilder> request : postRequests()) {
                assertSameAnswer(request.apply(hidden), request.apply(missing));
            }
        }
        for (UUID hidden : List.of(anonymousComment, commentOnHiddenPost)) {
            assertSameAnswer(reportRequest("comment", hidden), reportRequest("comment", missing));
            assertSameAnswer(delete("/v2/community/comments/{id}", hidden),
                    delete("/v2/community/comments/{id}", missing));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_post_likes", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_reports", Integer.class)).isZero();

        // 차단 전 익명 글은 다른 사람의 글과 똑같이 답한다.
        assertThat(changeLike(earlierPost, VIEWER, true)).isEqualTo(1);
        assertThat(mvc.perform(delete("/v2/community/posts/{id}", earlierPost)
                        .header("Authorization", bearer(VIEWER)))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        report(VIEWER, earlierPost, "spam");
    }

    private static List<Function<UUID, MockHttpServletRequestBuilder>> postRequests() {
        return List.of(
                id -> get("/v2/community/posts/{id}", id),
                id -> get("/v2/community/posts/{id}/comments", id),
                id -> post("/v2/community/posts/{id}/comments", id)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"댓글\"}"),
                id -> post("/v2/community/posts/{id}/likes", id),
                id -> delete("/v2/community/posts/{id}/likes", id),
                id -> patch("/v2/community/posts/{id}", id)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"제목\",\"body\":\"본문\"}"),
                id -> delete("/v2/community/posts/{id}", id),
                id -> reportRequest("post", id));
    }

    private static MockHttpServletRequestBuilder reportRequest(String type, UUID id) {
        return post("/v2/community/reports").contentType(MediaType.APPLICATION_JSON)
                .content("{\"target_type\":\"" + type + "\",\"target_id\":\"" + id + "\",\"reason\":\"spam\"}");
    }

    private void assertSameAnswer(MockHttpServletRequestBuilder hidden, MockHttpServletRequestBuilder missing)
            throws Exception {
        var actual = mvc.perform(hidden.header("Authorization", bearer(VIEWER))).andReturn().getResponse();
        var expected = mvc.perform(missing.header("Authorization", bearer(VIEWER))).andReturn().getResponse();
        assertThat(expected.getStatus()).isEqualTo(404);
        assertThat(actual.getStatus()).isEqualTo(404);
        assertThat(actual.getContentAsString()).isEqualTo(expected.getContentAsString());
    }

    private void insertBlock(UUID blocker, UUID blocked, OffsetDateTime createdAt) {
        jdbc.update("INSERT INTO user_blocks(id, blocker_id, blocked_id, created_at) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), blocker, blocked, createdAt);
    }

    /** 이미 번호를 받은 사람의 익명 댓글. */
    private UUID insertCommentKeepingAlias(UUID postId, UUID authorId, OffsetDateTime createdAt) {
        UUID id = insertComment(postId, authorId, false, createdAt);
        jdbc.update("UPDATE community_comments SET anonymous = TRUE WHERE id = ?", id);
        return id;
    }

    private List<String> postIds(UUID viewer) throws Exception {
        return values(json(mvc.perform(get("/v2/community/posts").header("Authorization", bearer(viewer))
                        .param("limit", "50"))
                .andReturn().getResponse().getContentAsString()).path("posts"), "id");
    }

    private List<String> commentIds(UUID viewer, UUID postId) throws Exception {
        return values(json(mvc.perform(get("/v2/community/posts/{post_id}/comments", postId)
                        .header("Authorization", bearer(viewer)))
                .andReturn().getResponse().getContentAsString()).path("comments"), "id");
    }

    private int detailStatus(UUID viewer, UUID postId) throws Exception {
        return mvc.perform(get("/v2/community/posts/{post_id}", postId).header("Authorization", bearer(viewer)))
                .andReturn().getResponse().getStatus();
    }

    private void report(UUID reporter, UUID postId, String reason) throws Exception {
        assertThat(mvc.perform(post("/v2/community/reports")
                        .header("Authorization", bearer(reporter))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target_type\":\"post\",\"target_id\":\"" + postId
                                + "\",\"reason\":\"" + reason + "\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(204);
    }

    private String postStatus(UUID postId) {
        return jdbc.queryForObject("SELECT status FROM community_posts WHERE id = ?", String.class, postId);
    }

    private void insertUser(UUID id, String nickname) {
        jdbc.update("INSERT INTO users(id, email, status) VALUES (?, NULL, 'active')", id);
        AccountFixtures.passGate(jdbc, id);
        jdbc.update("UPDATE user_profiles SET name = ? WHERE user_id = ?", nickname, id);
    }

    private UUID insertPost(UUID authorId, boolean anonymous, OffsetDateTime createdAt) {
        UUID id = UUID.randomUUID();
        UUID categoryId = jdbc.queryForObject(
                "SELECT id FROM community_categories WHERE slug = 'free'",
                UUID.class);
        jdbc.update("""
                INSERT INTO community_posts (
                    id, category_id, author_id, title, body, anonymous, status,
                    created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, 'visible', ?, ?)
                """, id, categoryId, authorId, "제목 " + id, "본문", anonymous,
                createdAt, createdAt);
        return id;
    }

    private UUID insertComment(
            UUID postId,
            UUID authorId,
            boolean anonymous,
            OffsetDateTime createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO community_comments (
                    id, post_id, author_id, body, anonymous, status, created_at, updated_at
                )
                VALUES (?, ?, ?, '댓글', ?, 'visible', ?, ?)
                """, id, postId, authorId, anonymous, createdAt, createdAt);
        jdbc.update("""
                UPDATE community_posts SET comment_count = comment_count + 1 WHERE id = ?
                """, postId);
        if (anonymous) {
            jdbc.update("""
                    INSERT INTO community_anonymous_aliases(id, post_id, user_id, ordinal)
                    VALUES (?, ?, ?, 1)
                    """, UUID.randomUUID(), postId, authorId);
        }
        return id;
    }

    private int viewCount(UUID postId) {
        return jdbc.queryForObject(
                "SELECT view_count FROM community_posts WHERE id = ?",
                Integer.class,
                postId);
    }

    private void assertStoredTimes(
            UUID id,
            String table,
            OffsetDateTime expectedCreatedAt,
            String expectedStatus) {
        OffsetDateTime createdAt = jdbc.queryForObject("""
                SELECT created_at
                FROM %s
                WHERE id = ?
                """.formatted(table), OffsetDateTime.class, id);
        OffsetDateTime updatedAt = jdbc.queryForObject("""
                SELECT updated_at
                FROM %s
                WHERE id = ?
                """.formatted(table), OffsetDateTime.class, id);
        String status = jdbc.queryForObject("""
                SELECT status
                FROM %s
                WHERE id = ?
                """.formatted(table), String.class, id);
        assertThat(createdAt).isEqualTo(expectedCreatedAt);
        assertThat(updatedAt).isAfter(expectedCreatedAt);
        assertThat(status).isEqualTo(expectedStatus);
    }

    private String bearer(UUID userId) {
        return "Bearer " + jwt.issueAccessToken(userId).value();
    }

    private JsonNode json(String body) throws Exception {
        return mapper.readTree(body);
    }

    private static List<String> values(JsonNode array, String field) {
        java.util.ArrayList<String> result = new java.util.ArrayList<>();
        array.forEach(item -> result.add(item.path(field).stringValue(null)));
        return result;
    }

    private static OffsetDateTime at(int second) {
        return OffsetDateTime.of(2026, 8, 8, 1, 2, second, 456789000, ZoneOffset.UTC);
    }
}
