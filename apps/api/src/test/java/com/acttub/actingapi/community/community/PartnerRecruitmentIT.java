package com.acttub.actingapi.community.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.support.AccountFixtures;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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

/** 연습 파트너 모집 글(SOMA-1309): 작성·구분·모집 중 목록·마감·차단·연락처 제한·1:1 메시지 문의. */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
class PartnerRecruitmentIT {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwt;

    UUID writer;
    UUID reader;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        writer = member("모집자");
        reader = member("관심자");
    }

    @Test
    void recruitmentIsMarkedByItsRowNotByTitleWords() throws Exception {
        JsonNode plain = json(post("/v2/community/posts"), writer,
                "{\"category_slug\":\"free\",\"title\":\"상대역 구해요 연습 파트너 모집\",\"body\":\"그냥 일반 글\"}", 201);
        assertThat(plain.path("partner_recruitment").isNull() || plain.path("partner_recruitment").isMissingNode()).isTrue();

        JsonNode recruit = recruit(writer, "저녁 연습할 분");
        assertThat(recruit.path("category_slug").stringValue(null)).isEqualTo("free");
        assertThat(recruit.path("anonymous").asBoolean()).isFalse();
        JsonNode info = recruit.path("partner_recruitment");
        assertThat(info.path("roles").stringValue(null)).isEqualTo("여자 주인공 상대역");
        assertThat(info.path("time_slots").stringValue(null)).isEqualTo("평일 저녁 8시 이후");
        assertThat(info.path("practice_mode").stringValue(null)).isEqualTo("online");
        assertThat(info.path("status").stringValue(null)).isEqualTo("open");
        assertThat(info.path("closed_at").isNull()).isTrue();

        JsonNode all = json(get("/v2/community/posts"), reader, null, 200);
        assertThat(all.path("posts")).hasSize(2);
        JsonNode openOnly = json(get("/v2/community/posts?recruiting=true"), reader, null, 200);
        assertThat(ids(openOnly.path("posts"))).containsExactly(recruit.path("id").stringValue(null));
    }

    @Test
    void onlyTheWriterCanCloseAndClosedPostsLeaveTheOpenList() throws Exception {
        String postId = recruit(writer, "마감할 글").path("id").stringValue(null);
        String other = recruit(writer, "계속 모집").path("id").stringValue(null);
        String plain = json(post("/v2/community/posts"), writer,
                "{\"category_slug\":\"free\",\"title\":\"일반\",\"body\":\"본문\"}", 201).path("id").stringValue(null);

        assertThat(detail(post("/v2/community/posts/" + postId + "/recruitment/close"), reader, null, 403))
                .isEqualTo("not_author");
        assertThat(detail(post("/v2/community/posts/" + plain + "/recruitment/close"), writer, null, 404))
                .isEqualTo("post_not_found");
        assertThat(detail(post("/v2/community/posts/" + UUID.randomUUID() + "/recruitment/close"), writer, null, 404))
                .isEqualTo("post_not_found");

        JsonNode closed = json(post("/v2/community/posts/" + postId + "/recruitment/close"), writer, null, 200);
        assertThat(closed.path("status").stringValue(null)).isEqualTo("closed");
        assertThat(closed.path("closed_at").stringValue(null)).isNotNull();
        String closedAt = closed.path("closed_at").stringValue(null);
        assertThat(json(post("/v2/community/posts/" + postId + "/recruitment/close"), writer, null, 200)
                .path("closed_at").stringValue(null)).as("다시 마감해도 그대로다").isEqualTo(closedAt);

        assertThat(ids(json(get("/v2/community/posts?recruiting=true"), reader, null, 200).path("posts")))
                .containsExactly(other);
        JsonNode detail = json(get("/v2/community/posts/" + postId), reader, null, 200);
        assertThat(detail.path("partner_recruitment").path("status").stringValue(null)).isEqualTo("closed");
        assertThat(ids(json(get("/v2/community/posts"), reader, null, 200).path("posts"))).contains(postId);
        JsonNode listed = json(get("/v2/community/posts"), reader, null, 200).path("posts");
        listed.forEach(item -> {
            if (postId.equals(item.path("id").stringValue(null))) {
                assertThat(item.path("partner_recruitment").path("status").stringValue(null)).isEqualTo("closed");
            }
        });
    }

    @Test
    void validationAndContactInfoAreRejectedAndNothingIsSaved() throws Exception {
        assertThat(detail(post("/v2/community/partner-recruitments"), writer,
                body("제목", "본문", "역할 010-1234-5678", "저녁", "online"), 422)).isEqualTo("community_contact_info");
        assertThat(detail(post("/v2/community/partner-recruitments"), writer,
                body("제목", "본문", "역할", "카톡 아이디 abc_123 으로", "online"), 422)).isEqualTo("community_contact_info");
        assertThat(detail(post("/v2/community/partner-recruitments"), writer,
                body("제목 010-1234-5678", "본문", "역할", "저녁", "online"), 422)).isEqualTo("community_contact_info");
        assertThat(detail(post("/v2/community/partner-recruitments"), writer,
                body("제목", "본문", "역할", "저녁", "phone"), 400)).isEqualTo("invalid_recruitment");
        MockHttpServletResponse unknown = perform(post("/v2/community/partner-recruitments"), writer,
                "{\"title\":\"t\",\"body\":\"b\",\"roles\":\"r\",\"time_slots\":\"s\",\"practice_mode\":\"online\",\"anonymous\":true}");
        assertThat(unknown.getStatus()).as("익명 칸은 받지 않는다").isEqualTo(422);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_posts", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_partner_recruitments", Integer.class)).isZero();
    }

    @Test
    void blockedWritersRecruitmentIsHiddenFromTheOpenList() throws Exception {
        String postId = recruit(writer, "차단 확인").path("id").stringValue(null);
        assertThat(ids(json(get("/v2/community/posts?recruiting=true"), reader, null, 200).path("posts")))
                .containsExactly(postId);
        json(post("/v2/community/blocks"), reader, "{\"user_id\":\"" + writer + "\"}", 204);
        assertThat(json(get("/v2/community/posts?recruiting=true"), reader, null, 200).path("posts")).isEmpty();
        assertThat(perform(get("/v2/community/posts/" + postId), reader, null).getStatus()).isEqualTo(404);
    }

    @Test
    void interestedMemberAsksThroughOneToOneMessageWithTheRecruitmentAsOrigin() throws Exception {
        JsonNode recruit = recruit(writer, "문의 확인");
        String authorId = recruit.path("author").path("id").stringValue(null);
        assertThat(authorId).isEqualTo(writer.toString());
        JsonNode conversation = json(post("/v2/messages/conversations"), reader,
                "{\"user_id\":\"" + authorId + "\",\"post_id\":\"" + recruit.path("id").stringValue(null) + "\"}", 201);
        assertThat(conversation.path("origin_post").path("title").stringValue(null)).isEqualTo("문의 확인");
    }

    private JsonNode recruit(UUID user, String title) throws Exception {
        return json(post("/v2/community/partner-recruitments"), user,
                body(title, "함께 대사 맞춰 볼 분을 찾습니다", "여자 주인공 상대역", "평일 저녁 8시 이후", "online"), 201);
    }

    private static String body(String title, String text, String roles, String slots, String mode) {
        return "{\"title\":\"%s\",\"body\":\"%s\",\"roles\":\"%s\",\"time_slots\":\"%s\",\"practice_mode\":\"%s\"}"
                .formatted(title, text, roles, slots, mode);
    }

    private UUID member(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        AccountFixtures.passGate(jdbc, id);
        jdbc.update("UPDATE user_profiles SET name=? WHERE user_id=?", name, id);
        return id;
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, UUID user, String body) throws Exception {
        request.header("Authorization", "Bearer " + jwt.issueAccessToken(user).value());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private JsonNode json(MockHttpServletRequestBuilder request, UUID user, String body, int status) throws Exception {
        MockHttpServletResponse response = perform(request, user, body);
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        String content = response.getContentAsString();
        return content.isEmpty() ? mapper.createObjectNode() : mapper.readTree(content);
    }

    private String detail(MockHttpServletRequestBuilder request, UUID user, String body, int status) throws Exception {
        return json(request, user, body, status).path("detail").stringValue(null);
    }

    private static List<String> ids(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.path("id").stringValue(null)));
        return values;
    }
}
