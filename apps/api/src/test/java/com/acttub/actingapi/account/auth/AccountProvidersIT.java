package com.acttub.actingapi.account.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.acttub.actingapi.platform.security.AccountSecrets;
import com.acttub.actingapi.integration.oidc.ProviderUnavailable;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.support.RecordingFailureReporter;
import com.acttub.actingapi.support.StubProviders;
import tools.jackson.databind.JsonNode;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

/**
 * account.login 의 "검증 방법" 가운데 제공자별 규칙 — 서버가 제공자에 묻는 자리(카카오 사용자 정보 API,
 * 애플·네이버 코드 교환)와 그것이 답하지 않을 때, 그리고 탈퇴 때 쓸 토큰을 어떻게 맡아 두는가.
 *
 * <p>바깥 호출은 전부 스텁이다({@link StubProviders}). 실제 제공자를 부르지 않는다. 요청 형식이 공식
 * 문서와 맞는지는 {@code integration/oidc} 의 테스트가 본다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
@Import({StubProviders.class, RecordingFailureReporter.Fixture.class})
class AccountProvidersIT {
    private static final AtomicInteger ADDRESSES = new AtomicInteger();
    private static final OffsetDateTime PUBLISHED = OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    AccountSecrets secrets;

    @Autowired
    StubProviders.StubAppleTokens apple;

    @Autowired
    RecordingFailureReporter failures;

    @Autowired
    StubProviders.StubKakaoUsers kakao;

    @Autowired
    StubProviders.StubKakaoTokens kakaoTokens;

    @Autowired
    StubProviders.StubNaverTokens naver;

    private final Map<String, UUID> documents = new LinkedHashMap<>();
    private String address;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users,consent_documents RESTART IDENTITY CASCADE");
        documents.clear();
        for (String type : List.of("terms", "privacy", "ai_analysis", "retention")) {
            UUID id = UUID.randomUUID();
            documents.put(type, id);
            jdbc.update("""
                    INSERT INTO consent_documents(id,type,version,title,body,required,published_at)
                    VALUES (?,?,'v1',?,?,?,?)
                    """, id, type, type + " 제목", type + " 본문", !"retention".equals(type), PUBLISHED);
        }
        address = "10.3.0." + ADDRESSES.incrementAndGet();
        apple.reset();
        kakao.reset();
        kakaoTokens.reset();
        naver.reset();
    }

    @Test
    @DisplayName("account.login: 제공자 목록 조회 — 켜 둔 제공자가 늘 같은 순서로 나오고 토큰이 만료돼 있어도 열린다")
    void accountLogin_providerListIsPublic() throws Exception {
        var response = mvc.perform(get("/v2/auth/providers").header("Authorization", "Bearer expired.token.value"))
                .andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(response.getContentAsString()))
                .isEqualTo(mapper.readTree("{\"providers\":[\"google\",\"apple\",\"kakao\",\"naver\"]}"));
    }

    @Test
    @DisplayName("account.login: 카카오 사용자 정보 API 가 답하지 않을 때 처음 온 카카오 신원은 502 이고 행이 없다 — 기존 카카오 회원은 로그인된다")
    void accountLogin_kakaoOutageReachesOnlyNewcomers() throws Exception {
        kakao.verifiedEmails.add("member@example.test");
        String member = signUp("kakao", "k-member|member@example.test");
        kakao.unavailable = true;

        var newcomer = perform("kakao", "k-new|new@example.test");

        assertThat(newcomer.getStatus()).isEqualTo(502);
        assertThat(mapper.readTree(newcomer.getContentAsString()))
                .isEqualTo(mapper.readTree("{\"detail\":\"provider_unavailable\"}"));
        assertThat(count("users")).as("계정은 만들어지지 않는다").isEqualTo(1);
        assertThat(count("user_identities")).isEqualTo(1);

        JsonNode existing = login("kakao", "k-member|member@example.test");

        assertThat(existing.path("result").stringValue(null)).isEqualTo("signed_in");
        assertThat(existing.path("user").path("id").stringValue(null)).isEqualTo(member);
        assertThat(kakao.askedUserIds).as("기존 회원은 제공자에 묻지 않는다").containsExactly("k-member", "k-new");
    }

    @Test
    @DisplayName("account.login: 이메일 제공에 동의하지 않은 카카오 신원은 물을 것이 없어 카카오 장애와 무관하게 가입이 열린다")
    void accountLogin_kakaoWithoutAnEmailNeverAsksTheUserApi() throws Exception {
        kakao.unavailable = true;

        JsonNode first = login("kakao", "k-no-email");

        assertThat(first.path("result").stringValue(null)).isEqualTo("signup_required");
        assertThat(kakao.askedUserIds).isEmpty();
    }

    @Test
    @DisplayName("account.login: 카카오가 인증하지 않은 이메일은 저장하지 않고, 기존 계정과 겹치면 409 다")
    void accountLogin_kakaoEmailCountsOnlyWhenKakaoVerifiedIt() throws Exception {
        signUp("google", "g-1|taken@example.test|verified");

        var conflict = perform("kakao", "k-1|taken@example.test");

        assertThat(conflict.getStatus()).isEqualTo(409);
        assertThat(mapper.readTree(conflict.getContentAsString()).path("providers"))
                .extracting(textNode -> textNode.stringValue(null)).containsExactly("google");

        JsonNode created = signup(login("kakao", "k-2|free@example.test").path("signup_token").stringValue(null));

        assertThat(created.path("user").path("email").isNull()).as("검증된 이메일만 저장한다").isTrue();
    }

    @Test
    @DisplayName("account.login: 네이버의 이메일은 @naver.com 이어도 검증된 것으로 보지 않는다 — 기존 계정과 겹치면 409, 가입하면 비어 있다")
    void accountLogin_naverEmailIsNeverTreatedAsVerified() throws Exception {
        signUp("google", "g-1|actor@naver.com|verified");

        var conflict = perform("naver", "n-1|Actor@Naver.com");

        assertThat(conflict.getStatus()).isEqualTo(409);
        assertThat(mapper.readTree(conflict.getContentAsString()).path("providers"))
                .extracting(textNode -> textNode.stringValue(null)).containsExactly("google");
        assertThat(jdbc.queryForList("SELECT provider FROM user_identities", String.class)).containsExactly("google");

        JsonNode created = signup(login("naver", "n-2|free@naver.com").path("signup_token").stringValue(null));
        assertThat(created.path("user").path("email").isNull()).isTrue();

        login("naver", "n-2|other@naver.com");
        assertThat(jdbc.queryForList("SELECT email FROM users WHERE email IS NOT NULL", String.class))
                .as("다시 로그인해도 채우지 않는다").containsExactly("actor@naver.com");
    }

    @Test
    @DisplayName("account.login: 네이버는 앱이 준 authorization code·code verifier·redirect URI·state 를 서버가 교환한다")
    void accountLogin_naverCodeIsExchangedByTheServer() throws Exception {
        login("naver", "n-1|actor@naver.com");

        assertThat(naver.exchanges).containsExactly(new StubProviders.StubNaverTokens.Exchange(
                "n-1|actor@naver.com", "naver-verifier", "actingapp://auth/naver", "naver-state"));
    }

    @Test
    @DisplayName("account.login: 네이버가 답하지 않으면 기존 회원도 502 다 — 로그인마다 코드 교환에 기대기 때문이다(결정 I-5)")
    void accountLogin_naverOutageReachesExistingMembersToo() throws Exception {
        signUp("naver", "n-1|actor@naver.com");
        naver.unavailable = true;

        var response = perform("naver", "n-1|actor@naver.com");

        assertThat(response.getStatus()).isEqualTo(502);
        assertThat(mapper.readTree(response.getContentAsString()))
                .isEqualTo(mapper.readTree("{\"detail\":\"provider_unavailable\"}"));
    }

    @Test
    @DisplayName("account.login: 네이버 코드가 이미 쓰였으면 401 이고, 코드나 code verifier 가 빠지면 422 배열이다")
    void accountLogin_naverCredentialsAreRequiredAndSingleUse() throws Exception {
        var used = perform("naver", "used-code");
        assertThat(used.getStatus()).isEqualTo(401);
        assertThat(mapper.readTree(used.getContentAsString()))
                .isEqualTo(mapper.readTree("{\"detail\":\"invalid_provider_token\"}"));

        var noVerifier = postLogin("{\"provider\":\"naver\",\"authorization_code\":\"n-1\"}");
        assertThat(noVerifier.getStatus()).isEqualTo(422);
        assertThat(mapper.readTree(noVerifier.getContentAsString())).isEqualTo(mapper.readTree("""
                {"detail":[{"type":"missing","loc":["body","code_verifier"],"msg":"Field required",
                  "input":{"provider":"naver"}}]}
                """));

        var noCode = postLogin("{\"provider\":\"naver\",\"code_verifier\":\"v\"}");
        assertThat(noCode.getStatus()).isEqualTo(422);
        assertThat(mapper.readTree(noCode.getContentAsString()).path("detail").path(0).path("loc"))
                .extracting(textNode -> textNode.stringValue(null)).containsExactly("body", "authorization_code");
        assertThat(naver.exchanges).as("빠진 값이 있으면 네이버를 부르지 않는다").isEmpty();
    }

    @Test
    @DisplayName("account.login: 웹의 카카오는 id_token 없이 낸 authorization code·code verifier·redirect URI 를 서버가 한 번만 교환한다 — 가입 제출은 다시 교환하지 않는다")
    void accountLogin_webKakaoCodeIsExchangedOnceAndSignupDoesNotExchangeAgain() throws Exception {
        JsonNode first = login(kakaoWeb("k-web"));

        assertThat(first.path("result").stringValue(null)).isEqualTo("signup_required");
        assertThat(kakaoTokens.exchanges).containsExactly(
                new StubProviders.StubKakaoTokens.Exchange("k-web", "kakao-verifier", "https://acttub.com/auth/kakao/web"));
        assertThat(count("users")).as("가입 제출 전에는 아무 행도 없다").isZero();

        JsonNode created = signup(first.path("signup_token").stringValue(null));

        assertThat(created.path("result").stringValue(null)).isEqualTo("signed_in");
        assertThat(created.path("user").path("email").isNull()).as("이메일 동의가 없으면 비어 있다").isTrue();
        assertThat(kakaoTokens.exchanges).as("한 번뿐인 코드를 가입 제출에서 다시 쓰지 않는다").hasSize(1);
        assertThat(jdbc.queryForMap("SELECT provider,provider_uid FROM user_identities"))
                .containsEntry("provider", "kakao").containsEntry("provider_uid", "k-web");
        assertThat(jdbc.queryForObject(
                "SELECT apple_token_encrypted IS NULL AND naver_token_encrypted IS NULL FROM user_identities",
                Boolean.class)).as("카카오 토큰은 저장하지 않는다").isTrue();
    }

    @Test
    @DisplayName("account.login: 앱에서 가입한 카카오 회원이 웹에서 코드로 로그인하면 같은 계정이다 — 같은 카카오 앱의 회원번호는 키 종류와 무관하게 같다")
    void accountLogin_webKakaoLoginReachesTheAccountCreatedInTheApp() throws Exception {
        String member = signUp("kakao", "k-1");
        assertThat(kakaoTokens.exchanges).as("앱 경로(id_token)는 코드 교환을 부르지 않는다").isEmpty();

        JsonNode web = login(kakaoWeb("k-1"));

        assertThat(web.path("result").stringValue(null)).isEqualTo("signed_in");
        assertThat(web.path("user").path("id").stringValue(null)).isEqualTo(member);
        assertThat(count("users")).isEqualTo(1);
        assertThat(count("user_identities")).isEqualTo(1);
    }

    @Test
    @DisplayName("account.login: 웹 카카오의 이메일은 앱과 같은 규칙이다 — 카카오가 검증했다고 알린 이메일만 기존 계정에 붙는다")
    void accountLogin_webKakaoEmailFollowsTheAppRules() throws Exception {
        signUp("google", "g-1|actor@example.test|verified");

        var unverified = perform(kakaoWeb("k-9|actor@example.test"));
        assertThat(unverified.getStatus()).isEqualTo(409);

        kakao.verifiedEmails.add("actor@example.test");
        JsonNode attached = login(kakaoWeb("k-9|actor@example.test"));
        assertThat(attached.path("result").stringValue(null)).isEqualTo("signed_in");
        assertThat(count("users")).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT provider FROM user_identities ORDER BY provider", String.class))
                .containsExactly("google", "kakao");
    }

    @Test
    @DisplayName("account.login: id_token 과 code 가 함께 오면 앱 경로가 이긴다 — 코드는 교환하지 않는다")
    void accountLogin_kakaoIdTokenWinsOverACode() throws Exception {
        Map<String, String> body = kakaoWeb("k-code");
        body.put("id_token", "k-token");

        JsonNode first = login(body);

        assertThat(first.path("result").stringValue(null)).isEqualTo("signup_required");
        assertThat(kakaoTokens.exchanges).isEmpty();
        assertThat(signup(first.path("signup_token").stringValue(null)).path("user").path("id").stringValue(null))
                .isNotBlank();
        assertThat(jdbc.queryForObject("SELECT provider_uid FROM user_identities", String.class)).isEqualTo("k-token");
    }

    @Test
    @DisplayName("account.login: 카카오가 답하지 않으면 웹 로그인은 기존 회원도 502 이고, 코드가 이미 쓰였으면 401, 웹 키가 거절되면 503 이다")
    void accountLogin_webKakaoFailuresAreMappedLikeNaver() throws Exception {
        signUp("kakao", "k-1");

        kakaoTokens.unavailable = true;
        var outage = perform(kakaoWeb("k-1"));
        assertThat(outage.getStatus()).isEqualTo(502);
        assertThat(mapper.readTree(outage.getContentAsString()))
                .isEqualTo(mapper.readTree("{\"detail\":\"provider_unavailable\"}"));
        assertThat(perform("kakao", "k-1").getStatus()).as("앱의 ID 토큰 경로는 영향이 없다").isEqualTo(200);
        kakaoTokens.unavailable = false;

        var used = perform(kakaoWeb("used-code"));
        assertThat(used.getStatus()).isEqualTo(401);
        assertThat(mapper.readTree(used.getContentAsString()))
                .isEqualTo(mapper.readTree("{\"detail\":\"invalid_provider_token\"}"));

        kakaoTokens.misconfigured = true;
        var misconfigured = perform(kakaoWeb("k-1"));
        assertThat(misconfigured.getStatus()).isEqualTo(503);
        assertThat(mapper.readTree(misconfigured.getContentAsString()))
                .isEqualTo(mapper.readTree("{\"detail\":\"provider_not_configured\"}"));
        assertThat(perform("kakao", "k-1").getStatus()).as("앱의 ID 토큰 경로는 영향이 없다").isEqualTo(200);
    }

    @Test
    @DisplayName("account.login: 웹 카카오는 code·code verifier·redirect URI 가 빠지면 422 배열이고 카카오를 부르지 않는다 — 아무것도 없으면 예전처럼 id_token 이다")
    void accountLogin_webKakaoCredentialsAreRequired() throws Exception {
        for (var missing : List.of(
                Map.entry("{\"provider\":\"kakao\"}", "id_token"),
                Map.entry("{\"provider\":\"kakao\",\"code_verifier\":\"v\",\"redirect_uri\":\"r\"}", "id_token"),
                Map.entry("{\"provider\":\"kakao\",\"authorization_code\":\"c\",\"redirect_uri\":\"r\"}",
                        "code_verifier"),
                Map.entry("{\"provider\":\"kakao\",\"authorization_code\":\"c\",\"code_verifier\":\"v\"}",
                        "redirect_uri"))) {
            var response = postLogin(missing.getKey());
            assertThat(response.getStatus()).as(missing.getKey()).isEqualTo(422);
            assertThat(mapper.readTree(response.getContentAsString()).path("detail").path(0).path("loc"))
                    .extracting(textNode -> textNode.stringValue(null)).containsExactly("body", missing.getValue());
        }
        assertThat(kakaoTokens.exchanges).isEmpty();
    }

    @Test
    @DisplayName("account.login: 네이버로 가입하면 refresh token 을 암호화해 저장하고, 다시 로그인하면 새 값으로 바뀐다")
    void accountLogin_naverRefreshTokenIsStoredEncryptedAndFollowsTheLatestLogin() throws Exception {
        signUp("naver", "n-1|actor@naver.com");
        String first = jdbc.queryForObject("SELECT naver_token_encrypted FROM user_identities", String.class);

        assertThat(first).matches("[dk]1:.+").doesNotContain("naver-refresh");
        assertThat(secrets.decrypt(first)).isEqualTo("naver-refresh:n-1|actor@naver.com");

        login("naver", "n-1|actor@naver.com|again");

        assertThat(secrets.decrypt(jdbc.queryForObject(
                "SELECT naver_token_encrypted FROM user_identities", String.class)))
                .isEqualTo("naver-refresh:n-1|actor@naver.com|again");
    }

    @Test
    @DisplayName("account.login: 애플 authorization code 는 로그인 요청에서 바로 바꾸고, 가입 제출 때 암호화해 신원에 저장한다")
    void accountLogin_appleCodeIsExchangedAtLoginAndStoredEncryptedAtSignup() throws Exception {
        JsonNode first = login("apple", "a-1|actor@example.test|verified");

        assertThat(apple.exchangedCodes).as("코드는 5분 동안 한 번만 쓸 수 있다").containsExactly("apple-code");
        assertThat(count("user_identities")).as("가입 제출 전에는 아무 행도 없다").isZero();
        assertThat(first.path("signup_token").stringValue(null)).doesNotContain("apple-grant");

        signup(first.path("signup_token").stringValue(null));

        String stored = jdbc.queryForObject("SELECT apple_token_encrypted FROM user_identities", String.class);
        assertThat(stored).matches("[dk]1:.+").doesNotContain("apple-grant");
        assertThat(secrets.decrypt(stored)).isEqualTo("apple-grant:apple-code");
    }

    @Test
    @DisplayName("account.login: 애플 토큰 교환이 답하지 않을 때 처음 온 애플 신원은 502 이고 행이 없다 — 기존 애플 회원은 로그인된다")
    void accountLogin_appleOutageReachesOnlyNewcomers() throws Exception {
        String member = signUp("apple", "a-member|member@example.test|verified");
        apple.reset();
        apple.unavailable = true;

        var newcomer = perform("apple", "a-new|new@example.test|verified");

        assertThat(newcomer.getStatus()).isEqualTo(502);
        assertThat(count("users")).isEqualTo(1);

        JsonNode existing = login("apple", "a-member|member@example.test|verified");

        assertThat(existing.path("user").path("id").stringValue(null)).isEqualTo(member);
        assertThat(apple.exchangedCodes).as("토큰을 이미 가진 기존 회원은 코드를 바꾸지 않는다").isEmpty();
    }

    @Test
    @DisplayName("account.login: 애플 authorization code 가 잘못됐거나 이미 쓰였으면 처음 온 신원은 401 이다")
    void accountLogin_appleCodeThatWasAlreadyUsedIsRejected() throws Exception {
        var response = postLogin("""
                {"provider":"apple","id_token":"a-1|actor@example.test|verified","authorization_code":"used-code"}
                """);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(mapper.readTree(response.getContentAsString()))
                .isEqualTo(mapper.readTree("{\"detail\":\"invalid_provider_token\"}"));
        assertThat(count("users")).isZero();
    }

    @Test
    @DisplayName("account.login: 0.1.0 이전에 가입해 애플 토큰이 없는 회원은 다음 로그인 때 채우고, 그때 애플이 답하지 않아도 로그인은 된다")
    void accountLogin_appleMemberWithoutATokenGetsOneAtTheNextLogin() throws Exception {
        String member = signUp("apple", "a-old|old@example.test|verified");
        jdbc.update("UPDATE user_identities SET apple_token_encrypted=NULL");
        apple.reset();
        apple.unavailable = true;

        failures.clear();

        assertThat(login("apple", "a-old|old@example.test|verified").path("user").path("id").stringValue(null))
                .isEqualTo(member);
        assertThat(jdbc.queryForObject("SELECT apple_token_encrypted FROM user_identities", String.class)).isNull();
        // 로그인은 되지만 바깥 의존의 실패는 삼키지 않는다(ADR-025) — 애플이 계속 답하지 않으면 탈퇴 때 폐기할
        // 토큰이 영영 채워지지 않는데, 보고가 없으면 아무도 모른다.
        assertThat(failures.reports()).singleElement().satisfies(report -> {
            assertThat(report.failure()).isInstanceOf(ProviderUnavailable.class);
            assertThat(report.kind()).isEqualTo(FailureKind.EXTERNAL);
            assertThat(report.context()).isEqualTo("AuthService.keepProviderToken");
        });

        apple.unavailable = false;
        login("apple", "a-old|old@example.test|verified");

        assertThat(secrets.decrypt(jdbc.queryForObject(
                "SELECT apple_token_encrypted FROM user_identities", String.class)))
                .isEqualTo("apple-grant:apple-code");
    }

    @Test
    @DisplayName("account.login: 토큰을 채우려던 애플 코드가 이미 쓰인 것이면 로그인은 되고 보고하지 않는다 — 예상된 거절이다")
    void accountLogin_aSpentAppleCodeWhileBackfillingIsNotReported() throws Exception {
        String member = signUp("apple", "a-old|old@example.test|verified");
        jdbc.update("UPDATE user_identities SET apple_token_encrypted=NULL");
        failures.clear();

        var response = postLogin("""
                {"provider":"apple","id_token":"a-old|old@example.test|verified","authorization_code":"used-code"}
                """);

        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        assertThat(mapper.readTree(response.getContentAsString()).path("user").path("id").stringValue(null))
                .isEqualTo(member);
        assertThat(failures.reports()).isEmpty();
    }

    @Test
    @DisplayName("account.login: 이메일 겹침으로 끝날 애플 로그인에는 한 번뿐인 코드를 쓰지 않는다")
    void accountLogin_appleCodeIsNotSpentOnALoginThatEndsInAConflict() throws Exception {
        signUp("google", "g-1|taken@example.test|verified");

        var conflict = perform("apple", "a-1|taken@example.test");

        assertThat(conflict.getStatus()).isEqualTo(409);
        assertThat(apple.exchangedCodes).isEmpty();
    }

    // ---- helpers ----

    private String signUp(String provider, String idToken) throws Exception {
        return signup(login(provider, idToken).path("signup_token").stringValue(null))
                .path("user").path("id").stringValue(null);
    }

    private JsonNode login(String provider, String idToken) throws Exception {
        var response = perform(provider, idToken);
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        return mapper.readTree(response.getContentAsString());
    }

    private MockHttpServletResponse perform(String provider, String idToken) throws Exception {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("provider", provider);
        if ("naver".equals(provider)) {
            body.put("authorization_code", idToken);
            body.put("code_verifier", "naver-verifier");
            body.put("redirect_uri", "actingapp://auth/naver");
            body.put("state", "naver-state");
        } else {
            body.put("id_token", idToken);
        }
        if ("apple".equals(provider)) {
            body.put("authorization_code", "apple-code");
        }
        return postLogin(mapper.writeValueAsString(body));
    }

    /** 웹의 카카오 로그인 요청. 스텁의 코드 교환이 받은 코드를 그대로 ID 토큰으로 돌려준다. */
    private static Map<String, String> kakaoWeb(String code) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("provider", "kakao");
        body.put("authorization_code", code);
        body.put("code_verifier", "kakao-verifier");
        body.put("redirect_uri", "https://acttub.com/auth/kakao/web");
        body.put("state", "kakao-state");
        return body;
    }

    private JsonNode login(Map<String, String> body) throws Exception {
        var response = perform(body);
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        return mapper.readTree(response.getContentAsString());
    }

    private MockHttpServletResponse perform(Map<String, String> body) throws Exception {
        return postLogin(mapper.writeValueAsString(body));
    }

    private MockHttpServletResponse postLogin(String json) throws Exception {
        return mvc.perform(post("/v2/auth/login")
                        .with(request -> {
                            request.setRemoteAddr(address);
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andReturn().getResponse();
    }

    private JsonNode signup(String token) throws Exception {
        List<Map<String, String>> decisions = documents.values().stream()
                .map(id -> Map.of("document_id", id.toString(), "action", "granted"))
                .toList();
        var response = mvc.perform(post("/v2/auth/signup")
                        .with(request -> {
                            request.setRemoteAddr(address);
                            return request;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("signup_token", token, "decisions", decisions))))
                .andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        return mapper.readTree(response.getContentAsString());
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}
