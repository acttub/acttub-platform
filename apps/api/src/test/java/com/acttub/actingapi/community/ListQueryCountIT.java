package com.acttub.actingapi.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.SqlRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** 목록 요청이 보내는 SQL 문장 수는 줄 수와 상관없이 같다 — 줄마다 한 번씩 더 묻는 코드가 다시 들어오면 실패한다. */
@SpringBootTest(properties = {
    "JWT_SECRET=test-secret",
    SqlRecorder.PROPERTY
})
@AutoConfigureMockMvc
class ListQueryCountIT {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    private UUID me;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        me = member("나");
    }

    @Test
    @DisplayName("게시판 글 목록")
    void posts() throws Exception {
        feedbackPost();
        List<String> one = statements("/v2/community/posts", "posts", 1);
        for (int i = 0; i < 5; i++) feedbackPost();

        assertThat(statements("/v2/community/posts", "posts", 6)).hasSameSizeAs(one);
    }

    @Test
    @DisplayName("메시지 대화 목록")
    void conversations() throws Exception {
        conversation();
        List<String> one = statements("/v2/messages/conversations", "conversations", 1);
        for (int i = 0; i < 5; i++) conversation();

        assertThat(statements("/v2/messages/conversations", "conversations", 6)).hasSameSizeAs(one);
    }

    /** 이 주소를 부르는 동안 보낸 문장. 토큰을 만들고 로그인을 확인하는 문장은 두 번 다 같다. */
    private List<String> statements(String url, String items, int size) throws Exception {
        String token = jwt.issueAccessToken(me).value();
        SqlRecorder.STATEMENTS.get().clear();
        var response = mvc.perform(get(url).header("Authorization", "Bearer " + token)).andReturn().getResponse();
        List<String> sent = List.copyOf(SqlRecorder.STATEMENTS.get());
        SqlRecorder.STATEMENTS.get().clear();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(response.getContentAsString()).path(items).size()).isEqualTo(size);
        return sent;
    }

    private UUID member(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        AccountFixtures.passGate(jdbc, id);
        jdbc.update("UPDATE user_profiles SET name=? WHERE user_id=?", name, id);
        return id;
    }

    private void conversation() {
        UUID id = UUID.randomUUID();
        UUID partner = member("상대");
        jdbc.update("""
                INSERT INTO direct_conversations(id,starter_user_id,recipient_user_id,last_message_at,created_at) VALUES (?,?,?,now(),now())
                """, id, partner, me);
        jdbc.update("""
                INSERT INTO direct_messages(id,conversation_id,sender_user_id,body,request_id,request_fingerprint,created_at)
                VALUES (?,?,?,'안녕하세요',?,?,now())
                """, UUID.randomUUID(), id, partner, UUID.randomUUID(), "0".repeat(64));
    }

    private void feedbackPost() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO community_posts(id,category_id,author_id,title,body,anonymous,status)
                VALUES (?,(SELECT id FROM community_categories WHERE slug='question'),?,'제목','본문',FALSE,'visible')
                """, id, member("글쓴이"));
        jdbc.update("INSERT INTO community_post_videos(id,duration_ms) VALUES (?,30000)", id);
    }
}
