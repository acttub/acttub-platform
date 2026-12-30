package com.acttub.actingapi.community.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.community.community.app.CommunityRepository;
import com.acttub.actingapi.community.community.app.CommunityRepository.NewPost;
import com.acttub.actingapi.community.community.app.CommunityRepository.WriteRequest;
import com.acttub.actingapi.community.community.app.DuplicateRequest;
import com.acttub.actingapi.support.AccountFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

/** 게시판 쓰기의 재전송(docs/specs/community/README.md 「요청 재전송」): 글·모집 글·피드백 요청 글·댓글이 {@code request_id} 로 한 번만 생긴다. */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
class CommunityReplayIT {
    private static final String POSTS = "/v2/community/posts";
    private static final String RECRUITMENTS = "/v2/community/partner-recruitments";
    private static final String FEEDBACK = "/v2/community/feedback-requests";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwt;
    @Autowired CommunityRepository community;

    UUID writer;
    UUID reader;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        writer = member("글쓴이");
        reader = member("댓글 쓴 사람");
    }

    @Test
    @DisplayName("같은 요청 id 의 글은 한 번만 생기고 처음 글을 200 으로 준다. 이미 붙은 사진의 판정보다 먼저다. 본문이 다르면 422 다")
    void aPostIsWrittenOnce() throws Exception {
        UUID image = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO community_post_images(id,uploader_id,object_key,mime_type,size_bytes,created_at,expires_at,uploaded_at)
                VALUES (?,?,?,'image/jpeg',1000,now(),now()+interval '10 minutes',now())
                """, image, writer, "community/" + image);
        Map<String, Object> body = postBody(UUID.randomUUID());
        body.put("image_ids", List.of(image));

        String first = id(send(post(POSTS), writer, body, 201), "id");
        assertThat(id(send(post(POSTS), writer, body, 200), "id")).isEqualTo(first);

        body.put("body", "다른 본문");
        assertThat(id(send(post(POSTS), writer, body, 422), "detail")).isEqualTo("request_fingerprint_mismatch");
        assertThat(count("community_posts")).isOne();
    }

    @Test
    @DisplayName("요청 id 는 쓴 사람마다 따로이고, 보내지 않는 옛 앱은 보낼 때마다 새 글이 된다")
    void requestIdsAreScopedToTheAuthorAndOptional() throws Exception {
        Map<String, Object> body = postBody(UUID.randomUUID());
        send(post(POSTS), writer, body, 201);
        send(post(POSTS), reader, body, 201);

        body.remove("request_id");
        send(post(POSTS), writer, body, 201);
        send(post(POSTS), writer, body, 201);
        assertThat(count("community_posts")).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_posts WHERE request_id IS NULL", Integer.class)).isEqualTo(2);
    }

    @Test
    @DisplayName("모집 글과 피드백 요청 글도 한 번만 생긴다. 다른 종류의 글이 같은 id 를 쓰면 본문이 다른 것이다")
    void recruitmentsAndFeedbackRequestsAreWrittenOnce() throws Exception {
        UUID request = UUID.randomUUID();
        Map<String, Object> recruitment = new HashMap<>(Map.of("title", "상대역 구해요", "body", "같이 연습해요", "roles", "상대역",
                "time_slots", "평일 저녁", "practice_mode", "online", "request_id", request));
        String recruited = id(send(post(RECRUITMENTS), writer, recruitment, 201), "id");
        MockHttpServletResponse replay = send(post(RECRUITMENTS), writer, recruitment, 200);
        assertThat(id(replay, "id")).isEqualTo(recruited);
        assertThat(mapper.readTree(replay.getContentAsString()).path("partner_recruitment").path("roles").asString()).isEqualTo("상대역");
        assertThat(count("community_partner_recruitments")).isOne();
        assertThat(id(send(post(POSTS), writer, postBody(request), 422), "detail")).isEqualTo("request_fingerprint_mismatch");

        UUID video = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms,created_at)
                VALUES (?,?,?,'video/mp4',1000,30000,now())
                """, video, writer, "video/" + video);
        Map<String, Object> feedback = Map.of("video_id", video, "question", "표정이 어색한가요?", "request_id", UUID.randomUUID());
        String asked = id(send(post(FEEDBACK), writer, feedback, 201), "post_id");
        // 그사이 영상 파일이 지워졌어도 재전송은 처음 결과를 준다.
        jdbc.update("UPDATE videos SET purged_at=now() WHERE id=?", video);
        assertThat(id(send(post(FEEDBACK), writer, feedback, 200), "post_id")).isEqualTo(asked);
        assertThat(count("community_post_videos")).isOne();
    }

    @Test
    @DisplayName("같은 요청 id 의 댓글은 한 번만 생기고 댓글 수와 알림도 한 번만 오른다")
    void aCommentIsWrittenOnceAndNotifiesOnce() throws Exception {
        String postId = id(send(post(POSTS), writer, postBody(null), 201), "id");
        Map<String, Object> body = new HashMap<>(Map.of("body", "잘 봤어요", "request_id", UUID.randomUUID()));

        String first = id(send(post(POSTS + "/" + postId + "/comments"), reader, body, 201), "id");
        assertThat(id(send(post(POSTS + "/" + postId + "/comments"), reader, body, 200), "id")).isEqualTo(first);
        body.put("body", "다른 댓글");
        assertThat(id(send(post(POSTS + "/" + postId + "/comments"), reader, body, 422), "detail"))
                .isEqualTo("request_fingerprint_mismatch");

        assertThat(count("community_comments")).isOne();
        assertThat(count("notifications")).isOne();
        assertThat(jdbc.queryForObject("SELECT comment_count FROM community_posts", Integer.class)).isOne();
    }

    @Test
    @DisplayName("처음 쓴 것을 지운 뒤 같은 요청이 다시 오면 되살리거나 새로 쓰지 않고 없는 글·댓글로 답한다")
    void aReplayAfterDeletionDoesNotWriteAgain() throws Exception {
        Map<String, Object> body = postBody(UUID.randomUUID());
        String postId = id(send(post(POSTS), writer, body, 201), "id");
        Map<String, Object> comment = Map.of("body", "잘 봤어요", "request_id", UUID.randomUUID());
        String commentId = id(send(post(POSTS + "/" + postId + "/comments"), reader, comment, 201), "id");

        send(delete("/v2/community/comments/" + commentId), reader, null, 204);
        assertThat(id(send(post(POSTS + "/" + postId + "/comments"), reader, comment, 404), "detail")).isEqualTo("comment_not_found");
        send(delete(POSTS + "/" + postId), writer, null, 204);
        assertThat(id(send(post(POSTS), writer, body, 404), "detail")).isEqualTo("post_not_found");
        assertThat(count("community_posts")).isOne();
        assertThat(count("community_comments")).isOne();
    }

    @Test
    @DisplayName("동시에 겹친 같은 요청은 하나만 쓰고 모두 그 글을 받는다")
    void overlappingRequestsWriteOnePost() throws Exception {
        int overlap = 6;
        Map<String, Object> body = postBody(UUID.randomUUID());
        CyclicBarrier together = new CyclicBarrier(overlap);
        List<Future<MockHttpServletResponse>> sent = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(overlap)) {
            for (int i = 0; i < overlap; i++) {
                sent.add(pool.submit(() -> {
                    together.await(20, TimeUnit.SECONDS);
                    return perform(post(POSTS), writer, body);
                }));
            }
            List<Integer> statuses = new ArrayList<>();
            List<String> ids = new ArrayList<>();
            for (Future<MockHttpServletResponse> each : sent) {
                MockHttpServletResponse response = each.get(30, TimeUnit.SECONDS);
                statuses.add(response.getStatus());
                ids.add(id(response, "id"));
            }
            assertThat(statuses).containsOnly(200, 201).containsOnlyOnce(201);
            assertThat(ids.stream().distinct()).hasSize(1);
        }
        assertThat(count("community_posts")).isOne();
    }

    @Test
    @DisplayName("저장소: 같은 요청 id 의 두 번째 쓰기는 글도 댓글도 통째로 되돌아간다")
    void theStoreRollsBackTheSecondWrite() {
        WriteRequest request = new WriteRequest(UUID.randomUUID(), "a".repeat(64));
        NewPost post = new NewPost("free", "제목", "본문", false, List.of(), null);
        UUID postId = community.createPost(writer, post, request).id();
        assertThatThrownBy(() -> community.createPost(writer, post, request)).isInstanceOf(DuplicateRequest.class);

        community.createComment(postId, reader, "댓글", false, null, request);
        assertThatThrownBy(() -> community.createComment(postId, reader, "댓글", false, null, request))
                .isInstanceOf(DuplicateRequest.class);
        assertThat(count("community_posts")).isOne();
        assertThat(count("community_comments")).isOne();
        assertThat(jdbc.queryForObject("SELECT comment_count FROM community_posts", Integer.class)).isOne();
    }

    private static Map<String, Object> postBody(UUID requestId) {
        Map<String, Object> body = new HashMap<>(Map.of("category_slug", "free", "title", "제목", "body", "본문"));
        if (requestId != null) {
            body.put("request_id", requestId);
        }
        return body;
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, UUID user, Object body, int expected) throws Exception {
        MockHttpServletResponse response = perform(request, user, body);
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expected);
        return response;
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, UUID user, Object body) throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        }
        return mvc.perform(request.header("Authorization", "Bearer " + jwt.issueAccessToken(user).value())).andReturn().getResponse();
    }

    private String id(MockHttpServletResponse response, String field) throws Exception {
        return mapper.readTree(response.getContentAsString()).path(field).asString();
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private UUID member(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id, email, status) VALUES (?, NULL, 'active')", id);
        AccountFixtures.passGate(jdbc, id);
        jdbc.update("UPDATE user_profiles SET name = ? WHERE user_id = ?", name, id);
        return id;
    }
}
