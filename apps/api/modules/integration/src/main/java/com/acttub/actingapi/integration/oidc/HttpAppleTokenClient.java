package com.acttub.actingapi.integration.oidc;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import com.acttub.actingapi.platform.json.LenientJson;
import tools.jackson.databind.json.JsonMapper;

/**
 * 애플 토큰 API 의 실물. 요청마다 client secret({@link AppleClientSecret})을 새로 만든다.
 *
 * <p>응답 본문과 요청 값(코드·토큰)은 로그에도 예외 메시지에도 싣지 않는다.
 */
@Component
public class HttpAppleTokenClient implements AppleTokenClient {
    static final String TOKEN_URL = "https://appleid.apple.com/auth/token";
    static final String REVOKE_URL = "https://appleid.apple.com/auth/revoke";
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    private final AppleClientSecret secret;
    private final Clock clock;
    private final RestClient http;

    @Autowired
    public HttpAppleTokenClient(
            @Value("${APPLE_TEAM_ID:}") String teamId,
            @Value("${APPLE_KEY_ID:}") String keyId,
            @Value("${APPLE_PRIVATE_KEY:}") String privateKeyPem,
            Clock clock) {
        this(teamId, keyId, privateKeyPem, clock, ProviderHttp.builder());
    }

    public HttpAppleTokenClient(
            String teamId, String keyId, String privateKeyPem, Clock clock, RestClient.Builder http) {
        this.secret = new AppleClientSecret(teamId, keyId, privateKeyPem, "APPLE");
        this.clock = clock;
        this.http = http.build();
    }

    @Override
    public String exchange(String authorizationCode, String clientId) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret(clientId));
        form.add("code", authorizationCode);
        form.add("grant_type", "authorization_code");
        ProviderHttp.Reply reply = post(TOKEN_URL, form);
        if (reply.status() == 200) {
            String refreshToken = text(reply.body(), "refresh_token");
            if (refreshToken == null) {
                throw new ProviderUnavailable("apple token response has no refresh_token");
            }
            Map<String, String> grant = new LinkedHashMap<>();
            grant.put("client_id", clientId);
            grant.put("refresh_token", refreshToken);
            try {
                return JSON.writeValueAsString(grant);
            } catch (Exception failure) {
                throw new IllegalStateException("failed to pack the apple grant", failure);
            }
        }
        String error = text(reply.body(), "error");
        if (reply.status() == 400 && "invalid_grant".equals(error)) {
            throw new InvalidIdentityToken("apple rejected the authorization code");
        }
        if (reply.status() == 400 && "invalid_client".equals(error)) {
            throw new ProviderConfigurationError("apple rejected the client secret");
        }
        throw new ProviderUnavailable("apple token endpoint answered " + reply.status());
    }

    @Override
    public void revoke(String grant) {
        String clientId;
        String refreshToken;
        try {
            JsonNode packed = JSON.readTree(grant);
            clientId = LenientJson.asText(packed.path("client_id"));
            refreshToken = LenientJson.asText(packed.path("refresh_token"));
        } catch (Exception failure) {
            throw new IllegalArgumentException("not an apple grant");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret(clientId));
        form.add("token", refreshToken);
        form.add("token_type_hint", "refresh_token");
        ProviderHttp.Reply reply = post(REVOKE_URL, form);
        if (reply.status() != 200) {
            throw new ProviderUnavailable("apple revoke endpoint answered " + reply.status());
        }
    }

    private ProviderHttp.Reply post(String url, MultiValueMap<String, String> form) {
        return ProviderHttp.send(http.post()
                .uri(url)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form), "apple");
    }

    private String clientSecret(String clientId) {
        return secret.sign(clientId, clock.instant());
    }

    private static String text(String body, String field) {
        try {
            JsonNode value = JSON.readTree(body).path(field);
            return value.isString() ? LenientJson.asText(value) : null;
        } catch (Exception notJson) {
            return null;
        }
    }
}
