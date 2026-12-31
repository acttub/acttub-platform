package com.acttub.actingapi.integration.oidc;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * 카카오 토큰 API(카카오 로그인 REST API 「토큰 받기」)의 실물. 요청 변수는 문서의 표 그대로다 — {@code grant_type},
 * {@code client_id}(REST API 키), {@code redirect_uri}(인가 요청과 같은 값), {@code code}, 클라이언트 시크릿이 켜진 키의
 * {@code client_secret}. PKCE 의 {@code code_verifier} 는 REST API 문서의 표에는 없지만 카카오가 인가 요청의
 * {@code code_challenge}(S256, 인가 서버 메타데이터의 {@code code_challenge_methods_supported})와 대조해 검증한다.
 * OpenID Connect 가 켜진 앱은 scope 없이도 {@code id_token} 을 함께 준다.
 *
 * <p>카카오의 실패는 HTTP 400 과 {@code error}·{@code error_code} 본문이다. 응답 본문과 요청 값(코드·토큰·시크릿)은 로그에도
 * 예외 메시지에도 싣지 않는다.
 */
@Component
public class HttpKakaoTokenClient implements KakaoTokenClient {
    static final String TOKEN_URL = "https://kauth.kakao.com/oauth/token";
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    private final String clientId;
    private final String clientSecret;
    private final RestClient http;

    @Autowired
    public HttpKakaoTokenClient(
            @Value("${KAKAO_WEB_CLIENT_ID:}") String clientId,
            @Value("${KAKAO_WEB_CLIENT_SECRET:}") String clientSecret) {
        this(clientId, clientSecret, ProviderHttp.builder());
    }

    public HttpKakaoTokenClient(String clientId, String clientSecret, RestClient.Builder http) {
        this.clientId = clientId == null ? "" : clientId.strip();
        this.clientSecret = clientSecret == null ? "" : clientSecret.strip();
        this.http = http.build();
    }

    @Override
    public String exchange(String authorizationCode, String codeVerifier, String redirectUri) {
        if (clientId.isEmpty() || clientSecret.isEmpty()) {
            throw new ProviderConfigurationError("KAKAO_WEB_CLIENT_ID or KAKAO_WEB_CLIENT_SECRET not configured");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("redirect_uri", redirectUri);
        form.add("code", authorizationCode);
        form.add("code_verifier", codeVerifier);
        ProviderHttp.Reply reply = ProviderHttp.send(http.post()
                .uri(TOKEN_URL)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form), "kakao");
        JsonNode body = json(reply.body());
        String error = body.path("error").isString() ? LenientJson.asText(body.path("error")) : null;
        if (reply.status() == 200 && error == null && body.path("id_token").isString()) {
            return LenientJson.asText(body.path("id_token"));
        }
        if (reply.status() >= 500 || reply.status() == 429) {
            throw new ProviderUnavailable("kakao token endpoint answered " + reply.status());
        }
        if ("invalid_client".equals(error) || "unauthorized_client".equals(error) || reply.status() == 401) {
            throw new ProviderConfigurationError("kakao rejected the client credentials");
        }
        if (error != null || reply.status() >= 400) {
            throw new InvalidIdentityToken("kakao rejected the authorization code");
        }
        // 200 인데 ID 토큰이 없다 — 콘솔에서 OpenID Connect 가 꺼졌을 때다. 코드가 틀린 것이 아니다.
        throw new ProviderUnavailable("kakao token endpoint answered without an id_token");
    }

    private static JsonNode json(String body) {
        try {
            JsonNode parsed = JSON.readTree(body);
            return parsed == null ? JSON.createObjectNode() : parsed;
        } catch (Exception notJson) {
            return JSON.createObjectNode();
        }
    }
}
