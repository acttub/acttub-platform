package com.acttub.actingapi.integration.oidc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import com.acttub.actingapi.platform.http.RestClients;
import com.acttub.actingapi.support.MutableClock;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * 애플 사용자 이전 API(SOMA-1245)를 가짜 응답으로 본다. 요청 모양은 애플 문서 「Transferring your apps and users to another
 * team」이다: access token 은 {@code client_credentials}·{@code scope=user.migration}, 이전 요청은 Bearer 와 폼.
 */
class AppleUserMigrationClientTest {
    private static final String CLIENT_ID = "com.acttub.app";
    private static final String SOURCE_TEAM = "9R3T6AUA7X";
    private static final Instant NOW = Instant.parse("2026-12-11T00:00:00Z");

    private KeyPair sourceKeys;
    private KeyPair targetKeys;
    private MutableClock clock;

    @BeforeEach
    void setUp() throws Exception {
        sourceKeys = ecKeys();
        targetKeys = ecKeys();
        clock = new MutableClock(NOW);
    }

    @Test
    @DisplayName("이전용 ID 받기: 보내는 팀 키로 access token 을 받고 sub·target·client 를 Bearer 와 함께 보낸다")
    void transferSubPostsTheDocumentedRequestsWithTheSendingTeamKey() throws Exception {
        RestClient.Builder builder = RestClients.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        List<MultiValueMap<String, String>> forms = new ArrayList<>();
        server.expect(requestTo(HttpAppleUserMigrationClient.TOKEN_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(capture(forms))
                .andRespond(withSuccess("{\"access_token\":\"source-at\",\"token_type\":\"Bearer\",\"expires_in\":3600}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo(HttpAppleUserMigrationClient.MIGRATION_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer source-at"))
                .andExpect(capture(forms))
                .andRespond(withSuccess("{\"transfer_sub\":\"t.0001\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(HttpAppleUserMigrationClient.MIGRATION_URL))
                .andExpect(header("Authorization", "Bearer source-at"))
                .andRespond(withSuccess("{\"transfer_sub\":\"t.0002\"}", MediaType.APPLICATION_JSON));

        HttpAppleUserMigrationClient client = client(builder, AppleUserMigrationClient.TARGET_TEAM_ID);
        assertThat(client.transferSub("old-sub-1", CLIENT_ID)).isEqualTo("t.0001");
        assertThat(client.transferSub("old-sub-2", CLIENT_ID)).as("받아 둔 access token 을 다시 쓴다").isEqualTo("t.0002");
        server.verify();

        MultiValueMap<String, String> token = forms.get(0);
        assertThat(token.getFirst("grant_type")).isEqualTo("client_credentials");
        assertThat(token.getFirst("scope")).isEqualTo("user.migration");
        assertThat(token.getFirst("client_id")).isEqualTo(CLIENT_ID);
        assertSignedBy(token.getFirst("client_secret"), sourceKeys, SOURCE_TEAM);

        MultiValueMap<String, String> migration = forms.get(1);
        assertThat(migration.getFirst("sub")).isEqualTo("old-sub-1");
        assertThat(migration.getFirst("target")).isEqualTo("D5M7KW6PDR");
        assertThat(migration.getFirst("client_id")).isEqualTo(CLIENT_ID);
        assertSignedBy(migration.getFirst("client_secret"), sourceKeys, SOURCE_TEAM);
    }

    @Test
    @DisplayName("새 ID 로 바꾸기: 받는 팀 키(APPLE_*)로 transfer_sub 를 보내고 받는 팀의 sub 를 받는다")
    void newSubExchangesWithTheReceivingTeamKey() throws Exception {
        RestClient.Builder builder = RestClients.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        List<MultiValueMap<String, String>> forms = new ArrayList<>();
        server.expect(requestTo(HttpAppleUserMigrationClient.TOKEN_URL))
                .andExpect(capture(forms))
                .andRespond(withSuccess("{\"access_token\":\"target-at\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(HttpAppleUserMigrationClient.MIGRATION_URL))
                .andExpect(header("Authorization", "Bearer target-at"))
                .andExpect(capture(forms))
                .andRespond(withSuccess("{\"sub\":\"new-sub-1\",\"email\":\"x@privaterelay.appleid.com\"}",
                        MediaType.APPLICATION_JSON));

        assertThat(client(builder, AppleUserMigrationClient.TARGET_TEAM_ID).newSub("t.0001", CLIENT_ID))
                .isEqualTo("new-sub-1");
        server.verify();
        assertSignedBy(forms.get(0).getFirst("client_secret"), targetKeys, AppleUserMigrationClient.TARGET_TEAM_ID);
        assertThat(forms.get(1).getFirst("transfer_sub")).isEqualTo("t.0001");
        assertThat(forms.get(1).containsKey("target")).isFalse();
        assertSignedBy(forms.get(1).getFirst("client_secret"), targetKeys, AppleUserMigrationClient.TARGET_TEAM_ID);
    }

    @Test
    @DisplayName("access token 은 만료 1분 전에 다시 받고, 이전 요청이 401 이면 한 번만 다시 받는다")
    void accessTokenIsRenewedBeforeExpiryAndOnceAfterA401() {
        RestClient.Builder builder = RestClients.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(HttpAppleUserMigrationClient.TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"at-1\",\"expires_in\":120}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(HttpAppleUserMigrationClient.MIGRATION_URL))
                .andExpect(header("Authorization", "Bearer at-1"))
                .andRespond(withSuccess("{\"transfer_sub\":\"t.1\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(HttpAppleUserMigrationClient.TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"at-2\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(HttpAppleUserMigrationClient.MIGRATION_URL))
                .andExpect(header("Authorization", "Bearer at-2"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        server.expect(requestTo(HttpAppleUserMigrationClient.TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"at-3\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(HttpAppleUserMigrationClient.MIGRATION_URL))
                .andExpect(header("Authorization", "Bearer at-3"))
                .andRespond(withSuccess("{\"transfer_sub\":\"t.2\"}", MediaType.APPLICATION_JSON));

        HttpAppleUserMigrationClient client = client(builder, AppleUserMigrationClient.TARGET_TEAM_ID);
        assertThat(client.transferSub("s1", CLIENT_ID)).isEqualTo("t.1");
        clock.set(NOW.plusSeconds(61));
        assertThat(client.transferSub("s2", CLIENT_ID)).isEqualTo("t.2");
        server.verify();
    }

    @Test
    @DisplayName("사용자별 거절은 사유 코드로, 무응답·5xx·429 는 제공자 장애로, 자격 거절은 설정 오류로 가른다")
    void failuresAreClassified() {
        assertThat(rejection(withStatus(HttpStatus.BAD_REQUEST)
                .body("{\"error\":\"invalid_request\"}").contentType(MediaType.APPLICATION_JSON)))
                .isEqualTo("invalid_request");
        assertThat(rejection(withStatus(HttpStatus.BAD_REQUEST)
                .body("{\"error\":\"<script>sub=old</script>\"}").contentType(MediaType.APPLICATION_JSON)))
                .as("애플이 준 값이 코드 모양이 아니면 상태만 싣는다").isEqualTo("http_400");
        assertThat(rejection(withSuccess("{}", MediaType.APPLICATION_JSON))).isEqualTo("no_transfer_sub");
        assertThatThrownBy(() -> afterToken(withStatus(HttpStatus.SERVICE_UNAVAILABLE)).transferSub("s", CLIENT_ID))
                .isInstanceOf(ProviderUnavailable.class);
        assertThatThrownBy(() -> afterToken(withStatus(HttpStatus.TOO_MANY_REQUESTS)).transferSub("s", CLIENT_ID))
                .isInstanceOf(ProviderUnavailable.class);
        assertThatThrownBy(() -> afterToken(withStatus(HttpStatus.BAD_REQUEST)
                        .body("{\"error\":\"invalid_client\"}").contentType(MediaType.APPLICATION_JSON))
                .transferSub("s", CLIENT_ID))
                .isInstanceOf(ProviderConfigurationError.class);
    }

    @Test
    @DisplayName("키가 없거나 애플이 토큰을 거절하거나 팀이 뒤바뀌었으면 설정 오류다")
    void configurationErrorsStopTheRun() {
        RestClient.Builder refusing = RestClients.builder();
        MockRestServiceServer.bindTo(refusing).build()
                .expect(requestTo(HttpAppleUserMigrationClient.TOKEN_URL))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST)
                        .body("{\"error\":\"invalid_client\"}").contentType(MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client(refusing, AppleUserMigrationClient.TARGET_TEAM_ID).transferSub("s", CLIENT_ID))
                .isInstanceOf(ProviderConfigurationError.class);

        HttpAppleUserMigrationClient unset = new HttpAppleUserMigrationClient(
                new AppleClientSecret("", "", "", "APPLE_MIGRATION_SOURCE"),
                new AppleClientSecret("", "", "", "APPLE"), clock, RestClients.builder());
        assertThatThrownBy(() -> unset.transferSub("s", CLIENT_ID))
                .isInstanceOf(ProviderConfigurationError.class)
                .hasMessageContaining("APPLE_MIGRATION_SOURCE_TEAM_ID");

        // APPLE_* 를 아직 바꾸지 않았다(보내는 팀 값). 교환하지 않는다.
        assertThatThrownBy(() -> client(RestClients.builder(), SOURCE_TEAM).newSub("t", CLIENT_ID))
                .isInstanceOf(ProviderConfigurationError.class)
                .hasMessageContaining("APPLE_TEAM_ID");
        // 보내는 팀 자리에 받는 팀 값을 넣었다.
        HttpAppleUserMigrationClient swapped = new HttpAppleUserMigrationClient(
                secret(sourceKeys, AppleUserMigrationClient.TARGET_TEAM_ID, "APPLE_MIGRATION_SOURCE"),
                secret(targetKeys, AppleUserMigrationClient.TARGET_TEAM_ID, "APPLE"), clock, RestClients.builder());
        assertThatThrownBy(() -> swapped.transferSub("s", CLIENT_ID)).isInstanceOf(ProviderConfigurationError.class);
    }

    // ---- helpers ----

    private String rejection(ResponseCreator migrationResponse) {
        try {
            afterToken(migrationResponse).transferSub("s", CLIENT_ID);
        } catch (AppleMigrationRejected rejected) {
            return rejected.reason();
        }
        throw new AssertionError("expected a rejection");
    }

    /** access token 은 주고 이전 요청에 {@code migrationResponse} 로 답하는 클라이언트. */
    private HttpAppleUserMigrationClient afterToken(ResponseCreator migrationResponse) {
        RestClient.Builder builder = RestClients.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(HttpAppleUserMigrationClient.TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"at\",\"expires_in\":3600}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(HttpAppleUserMigrationClient.MIGRATION_URL)).andRespond(migrationResponse);
        return client(builder, AppleUserMigrationClient.TARGET_TEAM_ID);
    }

    private HttpAppleUserMigrationClient client(RestClient.Builder builder, String targetTeam) {
        return new HttpAppleUserMigrationClient(
                secret(sourceKeys, SOURCE_TEAM, "APPLE_MIGRATION_SOURCE"),
                secret(targetKeys, targetTeam, "APPLE"), clock, builder);
    }

    private static AppleClientSecret secret(KeyPair keys, String team, String prefix) {
        // 환경변수로 들어오는 모양 — 줄바꿈이 `\n` 두 글자다.
        String pem = "-----BEGIN PRIVATE KEY-----\\n"
                + Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded())
                + "\\n-----END PRIVATE KEY-----";
        return new AppleClientSecret(team, "KEYID12345", pem, prefix);
    }

    private static void assertSignedBy(String clientSecret, KeyPair keys, String team) throws Exception {
        SignedJWT jwt = SignedJWT.parse(clientSecret);
        assertThat(jwt.verify(new ECDSAVerifier((ECPublicKey) keys.getPublic()))).isTrue();
        assertThat(jwt.getJWTClaimsSet().getIssuer()).isEqualTo(team);
        assertThat(jwt.getJWTClaimsSet().getSubject()).isEqualTo(CLIENT_ID);
        assertThat(jwt.getJWTClaimsSet().getAudience()).containsExactly("https://appleid.apple.com");
    }

    private static org.springframework.test.web.client.RequestMatcher capture(
            List<MultiValueMap<String, String>> forms) {
        return request -> forms.add(form(((MockClientHttpRequest) request).getBodyAsString()));
    }

    private static MultiValueMap<String, String> form(String body) {
        MultiValueMap<String, String> values = new LinkedMultiValueMap<>();
        for (String pair : body.split("&")) {
            int split = pair.indexOf('=');
            values.add(
                    java.net.URLDecoder.decode(pair.substring(0, split), java.nio.charset.StandardCharsets.UTF_8),
                    java.net.URLDecoder.decode(pair.substring(split + 1), java.nio.charset.StandardCharsets.UTF_8));
        }
        return values;
    }

    private static KeyPair ecKeys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }
}
