package com.acttub.actingapi.notification.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.notification.push.app.PushTarget;
import com.acttub.actingapi.notification.push.app.PushTokenRepository;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.PostgresContainerSupport;
import com.acttub.actingapi.support.RateLimitWindow;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * account.notification 의 "검증 방법" 가운데 서버의 몫 — 토글 셋과 푸시 토큰의 수명 — 을 HTTP 와 실제
 * Postgres 로 본다. 실제 폰에 알림이 오는지, 밤 10시 알람, 권한 안내는 앱 갈래와 사람이 본다. 챌린지
 * 알림의 발송은 challenge.notification 의 일이고 여기서는 토글과 토큰만 본다. "등록되지 않은 기기"와
 * 발송 실패는 {@code PushServiceTest}·{@code ExpoPushSenderTest} 가 본다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
class AccountNotificationIT {
    private static final AtomicInteger ADDRESSES = new AtomicInteger();
    private static final long TOGGLE_GATE = 528_109L;

    @Value("${spring.datasource.url}")
    private String databaseUrl;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    JwtService jwt;

    @Autowired
    PushTokenRepository tokens;

    private UUID member;
    private String bearer;

    @BeforeEach
    void setUp() {
        jdbc.execute("DROP TRIGGER IF EXISTS hold_token_delete ON push_tokens");
        jdbc.execute("TRUNCATE TABLE users,consent_documents RESTART IDENTITY CASCADE");
        jdbc.update("""
                INSERT INTO consent_documents(id,type,version,title,body,required,published_at)
                VALUES (?,'terms','v1','약관','본문',true,?)
                """, UUID.randomUUID(), OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        member = member();
        bearer = "Bearer " + jwt.issueAccessToken(member).value();
    }

    @Test
    @DisplayName("account.notification: 가입 직후 설정을 열면 토글 셋이 모두 켜져 있다")
    void accountNotification_everyToggleStartsOn() throws Exception {
        var response = mvc.perform(get("/v2/me/notification-settings").header("Authorization", bearer))
                .andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(response.getContentAsString())).isEqualTo(mapper.readTree("""
                {"analysis_done":true,"challenge":true,"evening_reminder":true}
                """));
    }

    @Test
    @DisplayName("account.notification: 바꿀 토글만 보내면 그것만 바뀌고 토글 셋 전체가 돌아온다. 하나만 꺼져 있으면 토큰은 남는다")
    void accountNotification_patchChangesOnlyWhatWasSentAndReturnsAllThree() throws Exception {
        register(bearer, "ExponentPushToken[phone]");

        JsonNode changed = patchSettings("{\"challenge\":false}", 200);

        assertThat(changed).isEqualTo(mapper.readTree("""
                {"analysis_done":true,"challenge":false,"evening_reminder":true}
                """));
        assertThat(patchSettings("{\"evening_reminder\":false}", 200)).isEqualTo(mapper.readTree("""
                {"analysis_done":true,"challenge":false,"evening_reminder":false}
                """));
        assertThat(count("push_tokens")).as("챌린지 알림만 끄면 토큰은 두고, 보내기 전에 토글을 읽어 거른다").isEqualTo(1);
    }

    @Test
    @DisplayName("account.notification: 분석 완료 토글을 끄면 분석이 끝나도 알릴 곳이 없고, 켜면 다시 생긴다")
    void accountNotification_analysisDoneToggleFiltersTheTargets() throws Exception {
        register(bearer, "ExponentPushToken[phone]");
        register(bearer, "ExponentPushToken[tablet]");
        UUID session = practiceRound(member);
        assertThat(tokens.analysisDoneTargets(session))
                .as("폰 두 대에 로그인했으면 둘 다 받는다")
                .extracting(PushTarget::token)
                .containsExactly("ExponentPushToken[phone]", "ExponentPushToken[tablet]");

        patchSettings("{\"analysis_done\":false}", 200);
        assertThat(tokens.analysisDoneTargets(session)).isEmpty();

        patchSettings("{\"analysis_done\":true}", 200);
        assertThat(tokens.analysisDoneTargets(session)).hasSize(2);
    }

    @Test
    @DisplayName("account.notification: 0.1.0 회차(practices)의 분석이 끝나도 주인의 단말을 찾고, 토글을 끄면 비운다(SOMA-844)")
    void accountNotification_practiceRoundFindsTheOwnersDevices() throws Exception {
        register(bearer, "ExponentPushToken[phone]");
        UUID round = practiceRound(member);

        assertThat(tokens.analysisDoneTargets(round)).extracting(PushTarget::token)
                .containsExactly("ExponentPushToken[phone]");

        patchSettings("{\"analysis_done\":false}", 200);
        assertThat(tokens.analysisDoneTargets(round)).isEmpty();
    }

    @Test
    @DisplayName("account.notification: 회차를 만들자마자 끝난 분석은 알리지 않는다. 앱이 이미 대화로 들어가 알림이 그 위에 뜬다")
    void accountNotification_analysisDoneAtOnceIsNotAnnounced() throws Exception {
        register(bearer, "ExponentPushToken[phone]");
        UUID round = practiceRound(member);
        jdbc.update("UPDATE practices SET created_at=now() WHERE id=?", round);

        assertThat(tokens.analysisDoneTargets(round)).isEmpty();
    }

    @Test
    @DisplayName("account.notification: 폰 두 대에 로그인한 회원이 토글 셋을 끄면 서버 토큰이 모두 사라지고 하나를 켜면 다시 등록된다")
    void accountNotification_turningAllPushesOffForgetsEveryDevice() throws Exception {
        UUID other = member();
        register(bearer, "ExponentPushToken[phone]");
        register(bearer, "ExponentPushToken[tablet]");
        register("Bearer " + jwt.issueAccessToken(other).value(), "ExponentPushToken[someone-else]");

        patchSettings("{\"analysis_done\":false}", 200);
        assertThat(tokensOf(member)).hasSize(2);
        patchSettings("{\"challenge\":false}", 200);
        assertThat(tokensOf(member)).hasSize(2);
        patchSettings("{\"evening_reminder\":false}", 200);

        assertThat(tokensOf(member)).isEmpty();
        assertThat(tokensOf(other)).as("남의 토큰은 그대로다").containsExactly("ExponentPushToken[someone-else]");

        // 둘 다 꺼져 있는 동안에는 다른 폰이 앱을 열어도 토큰이 되살아나지 않는다.
        register(bearer, "ExponentPushToken[tablet]");
        assertThat(tokensOf(member)).isEmpty();

        patchSettings("{\"evening_reminder\":true}", 200);
        register(bearer, "ExponentPushToken[tablet]");
        assertThat(tokensOf(member)).containsExactly("ExponentPushToken[tablet]");
    }

    @Test
    @DisplayName("account.notification: 토글 셋을 끄는 도중 다른 폰이 등록해도 토큰이 살아남지 않는다")
    void accountNotification_aRegistrationOverlappingTheSwitchOffDoesNotSurvive() throws Exception {
        register(bearer, "ExponentPushToken[phone]");
        patchSettings("{\"analysis_done\":false}", 200);
        patchSettings("{\"evening_reminder\":false}", 200);
        // 끄기 트랜잭션이 토글을 바꾼 뒤, 토큰을 지우는 문장 앞에서 멈춘다.
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION hold_token_delete() RETURNS trigger AS $$
                BEGIN
                    PERFORM pg_advisory_xact_lock_shared(%d);
                    RETURN NULL;
                END
                $$ LANGUAGE plpgsql
                """.formatted(TOGGLE_GATE));
        jdbc.execute("""
                CREATE TRIGGER hold_token_delete
                BEFORE DELETE ON push_tokens
                FOR EACH STATEMENT EXECUTE FUNCTION hold_token_delete()
                """);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try (java.sql.Connection gate = java.sql.DriverManager.getConnection(
                databaseUrl,
                PostgresContainerSupport.POSTGRES.getUsername(), PostgresContainerSupport.POSTGRES.getPassword())) {
            try (java.sql.Statement statement = gate.createStatement()) {
                statement.execute("SELECT pg_advisory_lock(" + TOGGLE_GATE + ")");
            }
            var switchingOff = pool.submit(() -> patchSettings("{\"challenge\":false}", 200));
            awaitLockWaiters(switchingOff, 1);
            // 다른 폰이 앱을 연다. 끄기가 아직 커밋되지 않아 "둘 다 꺼짐"이 보이지 않는다.
            var registering = pool.submit(() -> postToken(bearer, "ExponentPushToken[tablet]").getStatus());
            awaitLockWaiters(registering, 2);
            try (java.sql.Statement statement = gate.createStatement()) {
                statement.execute("SELECT pg_advisory_unlock(" + TOGGLE_GATE + ")");
            }

            switchingOff.get();
            assertThat(registering.get()).isEqualTo(204);
            assertThat(tokensOf(member)).as("둘 다 꺼진 회원의 토큰은 하나도 없다").isEmpty();
        } finally {
            pool.shutdownNow();
            jdbc.execute("DROP TRIGGER IF EXISTS hold_token_delete ON push_tokens");
        }
    }

    @Test
    @DisplayName("account.notification: 토글의 422 — 불리언이 아닌 값, 모르는 키, 빈 본문")
    void accountNotification_patchRejectsMalformedBodies() throws Exception {
        for (String body : List.of("{\"challenge\":\"off\"}", "{\"marketing\":true}", "{}")) {
            JsonNode error = patchSettings(body, 422);
            assertThat(error.path("detail").isArray()).as(body).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT notify_challenge FROM user_profiles WHERE user_id=?",
                Boolean.class, member)).isTrue();
    }

    @Test
    @DisplayName("account.notification: 동의를 결정하기 전에 토큰 등록 요청 — 403. 프로필을 채우기 전에도 403 이다")
    void accountNotification_registrationWaitsForTheGate() throws Exception {
        UUID undecided = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", undecided);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), undecided, "g-" + undecided);
        String token = "Bearer " + jwt.issueAccessToken(undecided).value();

        var beforeConsent = postToken(token, "ExponentPushToken[early]");
        assertThat(beforeConsent.getStatus()).isEqualTo(403);
        assertThat(mapper.readTree(beforeConsent.getContentAsString()).path("detail").stringValue(null))
                .isEqualTo("consent_required");

        AccountFixtures.grantAllConsents(jdbc, undecided);
        var beforeProfile = postToken(token, "ExponentPushToken[early]");
        assertThat(beforeProfile.getStatus()).isEqualTo(403);
        assertThat(mapper.readTree(beforeProfile.getContentAsString()).path("detail").stringValue(null))
                .isEqualTo("profile_required");
        assertThat(count("push_tokens")).as("동의 전에는 기기 정보를 받지 않는다").isZero();

        AccountFixtures.completeProfile(jdbc, undecided);
        assertThat(postToken(token, "ExponentPushToken[early]").getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT app_version FROM push_tokens WHERE token=?", String.class,
                "ExponentPushToken[early]")).isEqualTo("0.1.2");
    }

    @Test
    @DisplayName("account.notification: 액세스 토큰 없이 토큰 삭제 요청 — 204 이고 그 토큰 행이 없다. 만료된 토큰이 붙어 와도, 없는 토큰이어도 같은 204 다")
    void accountNotification_deletionNeedsNoLogin() throws Exception {
        register(bearer, "ExponentPushToken[phone]");
        register(bearer, "ExponentPushToken[tablet]");

        var bare = deleteToken(null, "ExponentPushToken[phone]");
        var stale = deleteToken("Bearer expired.token.value", "ExponentPushToken[tablet]");
        var unknown = deleteToken(null, "ExponentPushToken[never-registered]");

        for (var response : List.of(bare, stale, unknown)) {
            assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(204);
        }
        assertThat(count("push_tokens")).isZero();
    }

    @Test
    @DisplayName("account.notification: 토큰 삭제는 한 IP 에서 분당 60회까지다")
    void accountNotification_deletionIsLimitedPerIp() throws Exception {
        String address = "10.8.0." + ADDRESSES.incrementAndGet();
        RateLimitWindow.awaitRoom(Duration.ofSeconds(10));
        for (int request = 0; request < 60; request++) {
            assertThat(deleteFrom(address, "ExponentPushToken[x]").getStatus()).isEqualTo(204);
        }

        var limited = deleteFrom(address, "ExponentPushToken[x]");

        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(mapper.readTree(limited.getContentAsString()))
                .isEqualTo(mapper.readTree("{\"detail\":\"rate limit exceeded\"}"));
    }

    @Test
    @DisplayName("account.notification: 모르는 플랫폼이나 빈·너무 긴 토큰은 그 칸을 가리키는 422 이고 아무것도 저장하지 않는다")
    void accountNotification_registrationRejectsUnknownPlatformsAndBadTokens() throws Exception {
        var webPlatform = postToken(bearer, "ExponentPushToken[web]", "web");
        var blank = postToken(bearer, "   ");
        var tooLong = deleteToken(null, "x".repeat(513));

        for (var response : List.of(webPlatform, blank)) {
            assertThat(response.getStatus()).isEqualTo(422);
            assertThat(LenientJson.asText(mapper.readTree(response.getContentAsString()).at("/detail/0/type")))
                    .isEqualTo("value_error");
        }
        assertThat(tooLong.getStatus()).isEqualTo(422);
        assertThat(LenientJson.asText(mapper.readTree(tooLong.getContentAsString()).at("/detail/0/type")))
                .isEqualTo("string_too_long");
        assertThat(mapper.readTree(webPlatform.getContentAsString()).at("/detail/0/loc").toString())
                .isEqualTo("[\"body\",\"platform\"]");
        assertThat(LenientJson.asText(mapper.readTree(webPlatform.getContentAsString()).at("/detail/0/input"))).isEqualTo("web");
        assertThat(mapper.readTree(blank.getContentAsString()).at("/detail/0/loc").toString())
                .isEqualTo("[\"body\",\"token\"]");
        assertThat(count("push_tokens")).isZero();
    }

    @Test
    @DisplayName("account.notification: Expo 푸시 토큰의 꼴이 아닌 글자는 받지 않는다. 지우기는 옛 행을 치울 수 있게 꼴을 보지 않는다")
    void onlyExpoPushTokensAreRegistered() throws Exception {
        for (String token : List.of("phone", "ExponentPushToken", "ExponentPushToken[]", "ExponentPushToken[a b]",
                "ExponentPushToken[a]]", "FcmToken[abc]", "x ExponentPushToken[abc]")) {
            var response = postToken(bearer, token);
            assertThat(response.getStatus()).as(token).isEqualTo(422);
            assertThat(mapper.readTree(response.getContentAsString()).at("/detail/0/loc/1").asString()).isEqualTo("token");
            assertThat(deleteToken(bearer, token).getStatus()).as(token).isEqualTo(204);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM push_tokens", Integer.class)).isZero();

        register(bearer, "ExponentPushToken[aB3_-x]");
        register(bearer, "ExpoPushToken[tablet]");
    }

    @Test
    @DisplayName("account.notification: 푸시 토큰 검증 오류의 msg 도 다른 value_error 처럼 \"Value error, \" 로 시작한다")
    void accountNotification_pushTokenValueErrorsUseThePydanticMessage() throws Exception {
        var webPlatform = postToken(bearer, "ExponentPushToken[web]", "web");
        var blank = postToken(bearer, "   ");

        assertThat(LenientJson.asText(mapper.readTree(webPlatform.getContentAsString()).at("/detail/0/msg")))
                .isEqualTo("Value error, platform must be one of: ios, android");
        assertThat(LenientJson.asText(mapper.readTree(blank.getContentAsString()).at("/detail/0/msg")))
                .isEqualTo("Value error, token must be a non-empty string of at most 512 characters");
    }

    // ---- helpers ----

    private UUID member() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), id, "g-" + id);
        AccountFixtures.passGate(jdbc, id);
        return id;
    }

    private UUID practiceRound(UUID owner) {
        UUID video = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms)
                VALUES (?,?,?,'video/mp4',1000,12000)
                """, video, owner, "videos/" + video + ".mp4");
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,
                                      blockage_kind,sub_branch,situation,created_at)
                VALUES (?,?,?,?,1,'analyzing','legacy','표현','감정','문 앞에서 돌아선다',now() - interval '10 seconds')
                """, id, owner, video, id);
        return id;
    }

    private void register(String authorization, String token) throws Exception {
        assertThat(postToken(authorization, token).getStatus()).isEqualTo(204);
    }

    private MockHttpServletResponse postToken(String authorization, String token) throws Exception {
        return postToken(authorization, token, "ios");
    }

    private MockHttpServletResponse postToken(String authorization, String token, String platform) throws Exception {
        return mvc.perform(post("/v2/push-tokens")
                        .header("Authorization", authorization)
                        .header("X-Acttub-Client", "app/0.1.2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\",\"platform\":\"" + platform + "\"}"))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse deleteToken(String authorization, String token) throws Exception {
        var request = delete("/v2/push-tokens")
                .with(servlet -> {
                    servlet.setRemoteAddr("10.9.0." + ADDRESSES.incrementAndGet());
                    return servlet;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\"}");
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse deleteFrom(String address, String token) throws Exception {
        return mvc.perform(delete("/v2/push-tokens")
                        .with(servlet -> {
                            servlet.setRemoteAddr(address);
                            return servlet;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\"}"))
                .andReturn().getResponse();
    }

    private JsonNode patchSettings(String body, int status) throws Exception {
        var response = mvc.perform(patch("/v2/me/notification-settings")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return mapper.readTree(response.getContentAsString());
    }

    /** 요청이 끝났거나(잠금 없이 지나갔다) 잠금을 기다리는 요청이 {@code waiters} 개가 될 때까지 본다. */
    private void awaitLockWaiters(java.util.concurrent.Future<?> request, int waiters) throws Exception {
        java.time.Instant deadline = java.time.Instant.now().plusSeconds(20);
        while (java.time.Instant.now().isBefore(deadline)) {
            Integer waiting = jdbc.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname=current_database() AND wait_event_type='Lock'
                    """, Integer.class);
            if (request.isDone() || (waiting != null && waiting >= waiters)) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("the overlapping request neither finished nor waited");
    }

    private List<String> tokensOf(UUID owner) {
        return jdbc.queryForList("SELECT token FROM push_tokens WHERE user_id=? ORDER BY token", String.class, owner);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}
