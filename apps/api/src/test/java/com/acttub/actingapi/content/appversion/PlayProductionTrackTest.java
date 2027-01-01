package com.acttub.actingapi.content.appversion;

import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.List;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.acttub.actingapi.support.LocalHttp;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/**
 * Play 개발자 API 를 흉내 낸 서버로 본다 — 서비스 계정 키로 서명한 토큰 요청, 편집 열기 → 운영 트랙 읽기 → 편집 지우기.
 * 편집은 저장(commit)하지 않는다.
 */
class PlayProductionTrackTest {

    private static final String EDITS = "/apps/com.acttub.app/edits";
    private static final KeyPair KEYS = keys();

    private final Logger logger = (Logger) LoggerFactory.getLogger(PlayProductionTrack.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final WireMockServer server = new WireMockServer(LocalHttp.options());
    private int tokenStatus = 200;
    private String tokenReply = "{\"access_token\":\"t-1\",\"expires_in\":3599,\"token_type\":\"Bearer\"}";
    private String track = "{}";
    private int trackStatus = 200;

    private static KeyPair keys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    @BeforeEach
    void start() {
        server.start();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void stop() {
        logger.detachAppender(logs);
        logs.stop();
        server.stop();
    }

    // WireMock은 마지막 호출부터 돌려준다. 서명 확인과 요청 순서를 함께 본다.
    private List<String> calls() {
        return server.getAllServeEvents().reversed().stream().map(event -> {
            var request = event.getRequest();
            if (request.getUrl().equals("/token")) {
                String form = request.getBodyAsString();
                String assertion = URLDecoder.decode(form.replaceAll(".*assertion=([^&]*).*", "$1"), StandardCharsets.UTF_8);
                return "token " + verified(assertion);
            }
            return request.getMethod() + " " + request.getUrl() + " " + request.getHeader("Authorization");
        }).toList();
    }

    private static String verified(String assertion) {
        try {
            SignedJWT jwt = SignedJWT.parse(assertion);
            boolean signed = jwt.verify(new RSASSAVerifier((RSAPublicKey) KEYS.getPublic()));
            return signed + " " + jwt.getJWTClaimsSet().getIssuer() + " " + jwt.getJWTClaimsSet().getStringClaim("scope");
        } catch (Exception failure) {
            return "invalid";
        }
    }

    private String base() {
        return "http://127.0.0.1:" + server.port();
    }

    private String key() {
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8)).encodeToString(KEYS.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        return "{\"type\":\"service_account\",\"client_email\":\"reader@acttub.iam.gserviceaccount.com\","
                + "\"private_key_id\":\"k-1\",\"private_key\":\"" + pem.replace("\n", "\\n") + "\","
                + "\"token_uri\":\"" + base() + "/token\"}";
    }

    private PlayProductionTrack play(String key) {
        server.stubFor(post("/token").willReturn(jsonResponse(tokenReply, tokenStatus)));
        server.stubFor(post(EDITS).willReturn(okJson("{\"id\":\"e-1\",\"expiryTimeSeconds\":\"1764550000\"}")));
        server.stubFor(get(EDITS + "/e-1/tracks/production").willReturn(jsonResponse(track, trackStatus)));
        server.stubFor(delete(EDITS + "/e-1").willReturn(noContent()));
        return new PlayProductionTrack(key, "com.acttub.app", base() + "/apps/", AppStoreLookup.builder());
    }

    @Test
    void 다_나간_출시_중_가장_높은_판을_읽고_편집은_저장하지_않고_지운다() {
        track = """
                {"track":"production","releases":[
                  {"name":"29 (1.2.0)","versionCodes":["29"],"status":"inProgress","userFraction":0.2},
                  {"name":"1.0.2","status":"completed"},
                  {"name":"1.1.3","versionCodes":["28"],"status":"completed"}]}
                """;

        assertThat(play(key()).live()).contains(new AppVersion(1, 1, 3));
        assertThat(calls()).containsExactly(
                "token true reader@acttub.iam.gserviceaccount.com " + PlayProductionTrack.SCOPE,
                "POST /apps/com.acttub.app/edits Bearer t-1",
                "GET /apps/com.acttub.app/edits/e-1/tracks/production Bearer t-1",
                "DELETE /apps/com.acttub.app/edits/e-1 Bearer t-1");
    }

    @Test
    void 줄바꿈이_있는_base64도_읽고_새_토큰은_재사용한다() {
        track = "{\"releases\":[{\"name\":\"30 (1.2.0)\",\"status\":\"completed\"}]}";
        String json = key().replace("{", "{\"client_id\":\"12345\",");
        String encoded = Base64.getMimeEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
        PlayProductionTrack play = play(encoded);

        assertThat(play.live()).contains(new AppVersion(1, 2, 0));
        assertThat(play.live()).contains(new AppVersion(1, 2, 0));
        assertThat(calls().stream().filter(call -> call.startsWith("token"))).hasSize(1);
    }

    @Test
    void 단계적_출시_중이거나_이름에_판이_없으면_모른다() {
        track = "{\"releases\":[{\"name\":\"1.2.0\",\"status\":\"inProgress\",\"userFraction\":0.5},"
                + "{\"name\":\"1.1.9\",\"status\":\"halted\"},{\"name\":\"크래시 수정\",\"status\":\"completed\"}]}";

        assertThat(play(key()).live()).isEmpty();
    }

    @Test
    void 트랙을_못_읽어도_편집은_지우고_모른다고_답한다() {
        trackStatus = 403;
        track = "{\"error\":{\"code\":403}}";

        assertThat(play(key()).live()).isEmpty();
        assertThat(calls()).anyMatch(call -> call.startsWith("DELETE /apps/com.acttub.app/edits/e-1"));
        assertSafeWarning();
    }

    @Test
    void client_id와_private_key_id가_모두_없어도_서명한다() {
        track = "{\"releases\":[{\"name\":\"1.2.0\",\"status\":\"completed\"}]}";
        PlayProductionTrack play = play(key().replace("\"private_key_id\":\"k-1\",", ""));

        assertThat(play.keyGiven()).isTrue();
        assertThat(play.configured()).isTrue();
        assertThat(play.live()).contains(new AppVersion(1, 2, 0));
        assertThat(calls().getFirst()).isEqualTo("token true reader@acttub.iam.gserviceaccount.com " + PlayProductionTrack.SCOPE);
    }

    @Test
    void 빈_키와_읽을_수_없는_키를_구별하고_시작할_때만_경고한다() {
        PlayProductionTrack missing = play(" \n ");
        PlayProductionTrack broken = play("{\"client_email\":\"reader@example.invalid\",\"private_key\":\"broken\"}");
        assertThat(missing.keyGiven()).isFalse();
        assertThat(broken.keyGiven()).isTrue();
        for (PlayProductionTrack client : List.of(missing, broken, play("not-json"))) {
            assertThat(client.configured()).isFalse();
            assertThat(client.live()).isEmpty();
        }
        assertThat(calls()).isEmpty();
        assertThat(logs.list).hasSize(3).allSatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).isEqualTo(
                    "play service account missing or unreadable — android minimum version stays as is");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 503})
    void 토큰_발급이_거절되면_한_번만_부르고_예외_종류만_기록한다(int status) {
        tokenStatus = status;
        tokenReply = "{\"error\":\"secret-reply reader@acttub.iam.gserviceaccount.com " + base() + "/token k-1\"}";

        assertThat(play(key()).live()).isEmpty();
        assertThat(calls()).singleElement().satisfies(call -> assertThat(call).startsWith("token true "));
        assertSafeWarning();
    }

    @Test
    void 토큰_서버에_연결할_수_없어도_예외_종류만_기록한다() {
        PlayProductionTrack client = play(key());
        server.stop();

        assertThat(client.live()).isEmpty();
        assertThat(calls()).isEmpty();
        assertSafeWarning();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-json", "{\"expires_in\":3600}", "{\"access_token\":\"\",\"expires_in\":3600}"})
    void 토큰이_없는_응답으로는_편집을_열지_않는다(String body) {
        tokenReply = body;
        assertThat(play(key()).live()).isEmpty();
        assertThat(calls()).hasSize(1);
        assertSafeWarning();
    }

    private void assertSafeWarning() {
        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage())
                    .matches("play track read failed package=com\\.acttub\\.app reason=[\\w$]+")
                    .doesNotContain("reader@", "127.0.0.1", "k-1", "PRIVATE KEY", "secret-reply", "assertion");
        });
    }
}
