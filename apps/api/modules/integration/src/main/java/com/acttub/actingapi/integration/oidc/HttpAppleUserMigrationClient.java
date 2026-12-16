package com.acttub.actingapi.integration.oidc;

import java.time.Clock;
import java.time.Instant;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * 애플 사용자 이전 API 의 실물(SOMA-1245). 보내는 팀 키는 {@code APPLE_MIGRATION_SOURCE_*}, 받는 팀 키는 로그인과 같은
 * {@code APPLE_*} 다 — 이전 뒤에는 {@code APPLE_*} 를 받는 팀 값으로 바꾸므로 교환은 그때 돈다.
 *
 * <p>access token 은 팀마다 받아 두고 만료 1분 전에 다시 받는다. 이전 요청이 401 이면 받아 둔 것을 버리고 한 번만 다시 받는다.
 * 응답 본문과 요청 값(sub·이전용 ID·토큰)은 로그에도 예외 메시지에도 싣지 않는다.
 */
@Component
public class HttpAppleUserMigrationClient implements AppleUserMigrationClient {
    static final String TOKEN_URL = HttpAppleTokenClient.TOKEN_URL;
    static final String MIGRATION_URL = "https://appleid.apple.com/auth/usermigrationinfo";
    private static final long DEFAULT_TOKEN_SECONDS = 3600;
    private static final long TOKEN_MARGIN_SECONDS = 60;
    private static final Pattern ERROR_CODE = Pattern.compile("[a-z_]{1,40}");
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    private final Team source;
    private final Team target;
    private final Clock clock;
    private final RestClient http;

    @Autowired
    public HttpAppleUserMigrationClient(
            @Value("${APPLE_MIGRATION_SOURCE_TEAM_ID:}") String sourceTeamId,
            @Value("${APPLE_MIGRATION_SOURCE_KEY_ID:}") String sourceKeyId,
            @Value("${APPLE_MIGRATION_SOURCE_PRIVATE_KEY:}") String sourcePrivateKey,
            @Value("${APPLE_TEAM_ID:}") String targetTeamId,
            @Value("${APPLE_KEY_ID:}") String targetKeyId,
            @Value("${APPLE_PRIVATE_KEY:}") String targetPrivateKey,
            Clock clock) {
        this(new AppleClientSecret(sourceTeamId, sourceKeyId, sourcePrivateKey, "APPLE_MIGRATION_SOURCE"),
                new AppleClientSecret(targetTeamId, targetKeyId, targetPrivateKey, "APPLE"),
                clock, ProviderHttp.builder());
    }

    HttpAppleUserMigrationClient(
            AppleClientSecret source, AppleClientSecret target, Clock clock, RestClient.Builder http) {
        this.source = new Team(source);
        this.target = new Team(target);
        this.clock = clock;
        this.http = http.build();
    }

    @Override
    public String transferSub(String sub, String clientId) {
        if (TARGET_TEAM_ID.equals(source.secret.teamId())) {
            throw new ProviderConfigurationError("APPLE_MIGRATION_SOURCE_TEAM_ID is the receiving team");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("sub", sub);
        form.add("target", TARGET_TEAM_ID);
        return migrate(source, clientId, form, "transfer_sub");
    }

    @Override
    public String newSub(String transferSub, String clientId) {
        if (!TARGET_TEAM_ID.equals(target.secret.teamId())) {
            // 바꾸기 전의 APPLE_TEAM_ID(보내는 팀)로 교환하면 애플이 거절하거나 엉뚱한 팀의 sub 가 온다.
            throw new ProviderConfigurationError("APPLE_TEAM_ID is not the receiving team yet");
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("transfer_sub", transferSub);
        return migrate(target, clientId, form, "sub");
    }

    private String migrate(Team team, String clientId, MultiValueMap<String, String> values, String field) {
        ProviderHttp.Reply reply = postMigration(team, clientId, values);
        if (reply.status() == 401) {
            team.cached = null;
            reply = postMigration(team, clientId, values);
        }
        if (reply.status() == 200) {
            String value = text(reply.body(), field);
            if (value == null || value.isBlank()) {
                throw new AppleMigrationRejected("no_" + field);
            }
            return value;
        }
        String error = text(reply.body(), "error");
        if ("invalid_client".equals(error) || reply.status() == 401) {
            throw new ProviderConfigurationError("apple rejected the user migration client");
        }
        if (reply.status() >= 400 && reply.status() < 500 && reply.status() != 429) {
            throw new AppleMigrationRejected(
                    error != null && ERROR_CODE.matcher(error).matches() ? error : "http_" + reply.status());
        }
        throw new ProviderUnavailable("apple usermigrationinfo answered " + reply.status());
    }

    private ProviderHttp.Reply postMigration(Team team, String clientId, MultiValueMap<String, String> values) {
        String accessToken = accessToken(team, clientId);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>(values);
        form.add("client_id", clientId);
        form.add("client_secret", team.secret.sign(clientId, clock.instant()));
        return ProviderHttp.send(http.post()
                .uri(MIGRATION_URL)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form), "apple");
    }

    private String accessToken(Team team, String clientId) {
        Instant now = clock.instant();
        AccessToken cached = team.cached;
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return cached.value();
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("scope", "user.migration");
        form.add("client_id", clientId);
        form.add("client_secret", team.secret.sign(clientId, now));
        ProviderHttp.Reply reply = ProviderHttp.send(http.post()
                .uri(TOKEN_URL)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form), "apple");
        if (reply.status() == 200) {
            String value = text(reply.body(), "access_token");
            if (value == null || value.isBlank()) {
                throw new ProviderUnavailable("apple token response has no access_token");
            }
            long seconds = expiresIn(reply.body());
            team.cached = new AccessToken(value, now.plusSeconds(Math.max(0, seconds - TOKEN_MARGIN_SECONDS)));
            return value;
        }
        if (reply.status() == 400 || reply.status() == 401) {
            throw new ProviderConfigurationError("apple refused a user migration token to " + team.secret.settingPrefix());
        }
        throw new ProviderUnavailable("apple token endpoint answered " + reply.status());
    }

    private static long expiresIn(String body) {
        try {
            JsonNode value = JSON.readTree(body).path("expires_in");
            return value.isNumber() ? value.asLong() : DEFAULT_TOKEN_SECONDS;
        } catch (Exception notJson) {
            return DEFAULT_TOKEN_SECONDS;
        }
    }

    private static String text(String body, String field) {
        try {
            JsonNode value = JSON.readTree(body).path(field);
            return value.isString() ? LenientJson.asText(value) : null;
        } catch (Exception notJson) {
            return null;
        }
    }

    /** 한 팀의 키와 그 팀 앞으로 받아 둔 access token. */
    private static final class Team {
        final AppleClientSecret secret;
        volatile AccessToken cached;

        Team(AppleClientSecret secret) {
            this.secret = secret;
        }
    }

    private record AccessToken(String value, Instant expiresAt) {
        @Override
        public String toString() {
            return "AccessToken[expiresAt=" + expiresAt + "]";
        }
    }
}
