package com.acttub.actingapi.community.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.library.video.app.VideoStorage;
import com.acttub.actingapi.support.AccountFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 연습 영상 피드백 요청(community.feedback, SOMA-1307): 올리기·재생·철회·원본 삭제·연습 삭제·탈퇴·가림·차단 뒤 접근 범위. */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
@Import(FeedbackRequestIT.Storage.class)
class FeedbackRequestIT {
    @TestConfiguration
    static class Storage {
        @Bean
        @Primary
        VideoStorage stubVideoStorage() {
            VideoStorage storage = Mockito.mock(VideoStorage.class);
            Mockito.when(storage.configured()).thenReturn(true);
            Mockito.when(storage.presignPlayback(Mockito.anyString(), Mockito.anyInt()))
                    .thenAnswer(call -> "https://play.test/" + call.getArgument(0));
            return storage;
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    UUID author;
    UUID viewer;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        author = member("글쓴이");
        viewer = member("다른 배우");
    }

    @Test
    void anotherActorPlaysTheRequestedVideoAndTheAuthorGetsTheAnswerOnTheSamePost() throws Exception {
        UUID video = video(author, false);
        UUID postId = request(author, video, "표정이 어색한가요?", 201);

        JsonNode detail = send(get("/v2/community/posts/{id}", postId), viewer, 200);
        assertThat(detail.path("feedback_request").path("video_status").asString()).isEqualTo("shared");
        assertThat(detail.path("category_slug").asString()).isEqualTo("question");
        assertThat(detail.path("title").asString()).isEqualTo("연습 영상 피드백 부탁드려요");

        JsonNode playback = send(get("/v2/community/posts/{id}/feedback-video", postId), viewer, 200);
        assertThat(playback.path("status").asString()).isEqualTo("available");
        assertThat(playback.path("playback_url").asString()).isEqualTo("https://play.test/video/" + video);

        send(post("/v2/community/posts/{id}/comments", postId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"body\":\"처음 대사가 빨라요\"}"), viewer, 201);
        JsonNode comments = send(get("/v2/community/posts/{id}/comments", postId), author, 200);
        assertThat(comments.path("comments")).hasSize(1);
        // 영상은 복사되지 않았다: 영상 행은 하나이고 글은 영상 id 만 가리킨다.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM videos", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT video_id FROM community_post_videos WHERE id=?", UUID.class, postId))
                .isEqualTo(video);
    }

    @Test
    void youCannotAttachSomeoneElsesOrAPurgedVideoAndNoPostIsLeftBehind() throws Exception {
        UUID others = video(viewer, false);
        UUID purged = video(author, true);

        request(author, others, "질문", 404);
        request(author, purged, "질문", 422);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_posts", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_post_videos", Integer.class)).isZero();
    }

    @Test
    void withdrawingStopsPlaybackAtOnceButKeepsThePostAndComments() throws Exception {
        UUID postId = request(author, video(author, false), "질문", 201);
        send(post("/v2/community/posts/{id}/comments", postId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"body\":\"의견\"}"), viewer, 201);

        assertThat(send(delete("/v2/community/posts/{id}/feedback-video", postId), viewer, 403).path("detail").asText())
                .isEqualTo("not_author");
        send(delete("/v2/community/posts/{id}/feedback-video", postId), author, 204);
        send(delete("/v2/community/posts/{id}/feedback-video", postId), author, 204);

        JsonNode playback = send(get("/v2/community/posts/{id}/feedback-video", postId), viewer, 200);
        assertThat(playback.path("status").asString()).isEqualTo("withdrawn");
        assertThat(playback.path("playback_url").isNull()).isTrue();
        assertThat(send(get("/v2/community/posts/{id}", postId), viewer, 200)
                .path("feedback_request").path("video_status").asString()).isEqualTo("withdrawn");
        assertThat(send(get("/v2/community/posts/{id}/comments", postId), author, 200).path("comments")).hasSize(1);
    }

    @Test
    void deletingOrPurgingTheOriginalMakesThePostVideoUnavailableWithoutDeletingThePost() throws Exception {
        UUID deleted = video(author, false);
        UUID purged = video(author, false);
        UUID deletedPost = request(author, deleted, "질문1", 201);
        UUID purgedPost = request(author, purged, "질문2", 201);

        jdbc.update("DELETE FROM videos WHERE id=?", deleted);
        jdbc.update("UPDATE videos SET purged_at=now() WHERE id=?", purged);

        for (UUID id : new UUID[] {deletedPost, purgedPost}) {
            assertThat(send(get("/v2/community/posts/{id}/feedback-video", id), viewer, 200).path("status").asString())
                    .isEqualTo("unavailable");
            send(get("/v2/community/posts/{id}", id), viewer, 200);
        }
    }

    @Test
    void deletingTheRequestPostLeavesThePrivateOriginal() throws Exception {
        UUID video = video(author, false);
        UUID postId = request(author, video, "질문", 201);

        send(delete("/v2/community/posts/{id}", postId), author, 204);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM videos WHERE id=?", Integer.class, video)).isEqualTo(1);
        assertThat(send(get("/v2/community/posts/{id}/feedback-video", postId), viewer, 404).path("detail").asText())
                .isEqualTo("post_not_found");
    }

    @Test
    void blockedAndHiddenPostsAndOrdinaryPostsGiveNoVideo() throws Exception {
        UUID postId = request(author, video(author, false), "질문", 201);
        UUID ordinary = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO community_posts(id, category_id, author_id, title, body, anonymous, status)
                VALUES (?, (SELECT id FROM community_categories WHERE slug='free'), ?, 't', 'b', false, 'visible')
                """, ordinary, author);
        send(get("/v2/community/posts/{id}/feedback-video", ordinary), viewer, 404);

        jdbc.update("UPDATE community_posts SET status='hidden' WHERE id=?", postId);
        send(get("/v2/community/posts/{id}/feedback-video", postId), viewer, 404);
        jdbc.update("UPDATE community_posts SET status='visible' WHERE id=?", postId);

        send(post("/v2/community/blocks").contentType(MediaType.APPLICATION_JSON)
                .content("{\"user_id\":\"" + author + "\"}"), viewer, 204);
        send(get("/v2/community/posts/{id}/feedback-video", postId), viewer, 404);
    }

    @ParameterizedTest(name = "보관·활용 동의 {0}")
    @ValueSource(booleans = {true, false})
    void deletingThePracticeStopsOthersFromPlayingItEvenWhenTheFileIsKept(boolean retained) throws Exception {
        UUID video = video(author, false);
        practice(author, video);
        retention(author, retained);
        UUID postId = request(author, video, "질문", 201);
        assertPlayback(postId, "available");

        send(delete("/v2/practices/{id}/group", video), author, 204);

        assertPlayback(postId, "unavailable");
        assertThat(keptFiles(video)).isEqualTo(retained ? 1 : 0);
    }

    @ParameterizedTest(name = "보관·활용 동의 {0}")
    @ValueSource(booleans = {true, false})
    void withdrawingTheAccountStopsOthersFromPlayingItEvenWhenTheFileIsKept(boolean retained) throws Exception {
        UUID video = video(author, false);
        retention(author, retained);
        UUID postId = request(author, video, "질문", 201);
        assertPlayback(postId, "available");

        send(delete("/v2/me"), author, 200);

        assertPlayback(postId, "unavailable");
        assertThat(keptFiles(video)).isEqualTo(retained ? 1 : 0);
    }

    private void assertPlayback(UUID postId, String status) throws Exception {
        JsonNode playback = send(get("/v2/community/posts/{id}/feedback-video", postId), viewer, 200);
        assertThat(playback.path("status").asString()).isEqualTo(status);
        assertThat(playback.path("playback_url").isNull()).isEqualTo(!"available".equals(status));
    }

    /** 파일이 남아 있는 영상 행의 수. 보관에 동의했으면 지운 뒤에도 남는다. */
    private int keptFiles(UUID video) {
        return jdbc.queryForObject("SELECT count(*) FROM videos WHERE id=? AND purged_at IS NULL", Integer.class, video);
    }

    private void practice(UUID owner, UUID video) {
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,blockage_kind,sub_branch,created_at,updated_at)
                VALUES (?,?,?,?,1,'conversing','legacy','표현','감정',now(),now())
                """, video, owner, video, video);
    }

    private void retention(UUID user, boolean granted) {
        assertThat(jdbc.update("""
                INSERT INTO user_consents(id,user_id,document_id,action,occurred_at)
                SELECT ?,?,id,?,now()+interval '1 second' FROM consent_documents WHERE type='retention' AND locale='ko' ORDER BY published_at DESC,id DESC LIMIT 1
                """, UUID.randomUUID(), user, granted ? "granted" : "declined")).isEqualTo(1);
    }

    private UUID request(UUID user, UUID video, String question, int expected) throws Exception {
        MockHttpServletResponse response = mvc.perform(post("/v2/community/feedback-requests")
                        .header("Authorization", "Bearer " + jwt.issueAccessToken(user).value())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("video_id", video, "question", question))))
                .andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expected);
        return expected == 201 ? UUID.fromString(mapper.readTree(response.getContentAsString()).path("post_id").asString()) : null;
    }

    private JsonNode send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder, UUID user, int expected)
            throws Exception {
        MockHttpServletResponse response = mvc.perform(builder
                        .header("Authorization", "Bearer " + jwt.issueAccessToken(user).value()))
                .andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expected);
        String body = response.getContentAsString();
        return body.isEmpty() ? mapper.nullNode() : mapper.readTree(body);
    }

    private UUID member(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id, email, status) VALUES (?, NULL, 'active')", id);
        AccountFixtures.passGate(jdbc, id);
        jdbc.update("UPDATE user_profiles SET name = ? WHERE user_id = ?", name, id);
        return id;
    }

    private UUID video(UUID owner, boolean purged) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms,purged_at,created_at)
                VALUES (?,?,?,'video/mp4',1000,30000,?,now())
                """, id, owner, "video/" + id, purged ? java.sql.Timestamp.from(java.time.Instant.now()) : null);
        return id;
    }
}
