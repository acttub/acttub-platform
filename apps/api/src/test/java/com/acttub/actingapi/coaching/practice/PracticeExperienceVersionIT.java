package com.acttub.actingapi.coaching.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.support.AccountFixtures;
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

@SpringBootTest(properties = {
    "JWT_SECRET=test-secret",
    "ACTTUB_THREE_LAYERS_ENABLED=false"})
@AutoConfigureMockMvc
class PracticeExperienceVersionIT {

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
    private UUID video;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        member = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", member);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), member, "g-" + member);
        AccountFixtures.passGate(jdbc, member);
        bearer = "Bearer " + jwt.issueAccessToken(member).value();
        video = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms)
                VALUES (?,?,?,'video/mp4',1000,12000)
                """, video, member, "videos/" + member + "/" + video + ".mp4");
    }

    @Test
    @DisplayName("practice.start: 옛 신형 생성 스위치가 false 로 남아 있어도 헤더가 three_layers_v1 이면 experience_version 은 three_layers_v1 이다")
    void practiceStart_theContractHeaderAloneChoosesTheNewExperience() throws Exception {
        assertExperience(start(true), "three_layers_v1");
    }

    @Test
    @DisplayName("practice.start: 계약 헤더가 없는 구형 클라이언트의 회차는 legacy 다")
    void practiceStart_withoutTheContractHeaderStaysLegacy() throws Exception {
        assertExperience(start(false), "legacy");
    }

    private MockHttpServletResponse start(boolean contractHeader) throws Exception {
        var request = post("/v2/practices")
                .header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"request_id\":\"" + UUID.randomUUID() + "\",\"video_id\":\"" + video + "\"}");
        return mvc.perform(contractHeader ? request.header("X-Acttub-Contract", "three_layers_v1") : request)
                .andReturn().getResponse();
    }

    private void assertExperience(MockHttpServletResponse response, String expected) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        assertThat(mapper.readTree(response.getContentAsString()).path("experience_version").stringValue(null))
                .isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT experience_version FROM practices", String.class)).isEqualTo(expected);
    }
}
