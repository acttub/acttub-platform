package com.acttub.actingapi.account.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.acttub.actingapi.support.StubProviders;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * account.login: 카카오·네이버 설정(키)이 하나도 없는 서버. 그래도 서버는 뜨고, 모르는 제공자(400)와 설정이 빠진 제공자(503, 운영
 * 사고)를 가른다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
@Import(StubProviders.class)
class AccountUnconfiguredProvidersIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
    }

    @Test
    @DisplayName("account.login: 모르는 제공자로 로그인 — 400 이고 행이 없다")
    void accountLogin_loginWithAnUnknownProviderIsUnsupported() throws Exception {
        var response = mvc.perform(post("/v2/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"provider\":\"facebook\",\"id_token\":\"f-1\"}"))
                .andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(mapper.readTree(response.getContentAsString()))
                .isEqualTo(mapper.readTree("{\"detail\":\"unsupported_provider\"}"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isZero();
    }

    @Test
    @DisplayName("account.login: 설정이 없는 제공자의 연결 끊기 콜백은 503 이다")
    void accountLogin_disconnectCallbackWithoutProviderSettingsIsNotConfigured() throws Exception {
        var naverCallback = mvc.perform(post("/v2/auth/providers/naver/disconnect")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("clientId", "x").param("encryptUniqueId", "y")
                        .param("timestamp", "1").param("signature", "z"))
                .andReturn().getResponse();
        var kakaoCallback = mvc.perform(post("/v2/auth/providers/kakao/disconnect")
                        .header("Authorization", "KakaoAK anything")
                        .param("app_id", "1").param("user_id", "2"))
                .andReturn().getResponse();

        for (var response : java.util.List.of(naverCallback, kakaoCallback)) {
            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(mapper.readTree(response.getContentAsString()))
                    .isEqualTo(mapper.readTree("{\"detail\":\"provider_not_configured\"}"));
        }
    }
}
