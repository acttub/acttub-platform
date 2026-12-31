package com.acttub.actingapi.account.auth;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.time.Clock;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

import com.acttub.actingapi.integration.oidc.AppleTokenClient;
import com.acttub.actingapi.integration.oidc.InvalidIdentityToken;
import com.acttub.actingapi.integration.oidc.KakaoTokenClient;
import com.acttub.actingapi.integration.oidc.KakaoUserClient;
import com.acttub.actingapi.integration.oidc.NaverTokenClient;
import com.acttub.actingapi.integration.oidc.ProviderConfigurationError;
import com.acttub.actingapi.integration.oidc.ProviderIdentity;
import com.acttub.actingapi.integration.oidc.ProviderRegistry;
import com.acttub.actingapi.integration.oidc.ProviderUnavailable;
import com.acttub.actingapi.integration.oidc.UnsupportedProviderError;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.security.AccountSecrets;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 로그인·가입 제출의 규칙. 토큰을 주고 바꾸고 끊는 일은 {@link SessionTokens} 가 한다.
 *
 * <p>레이트리밋은 여기 없다 — 요청의 출처(IP·주체)로 세는 일이라 요청을 받는 자리에 남는다.
 *
 * <p>계정 모듈에서 외부 연동 모듈의 {@code integration/oidc}를 직접 부른다.
 */
@Service
class AuthService {
    private final ProviderRegistry providers;
    private final AppleTokenClient appleTokens;
    private final KakaoTokenClient kakaoTokens;
    private final KakaoUserClient kakaoUsers;
    private final NaverTokenClient naverTokens;
    private final PostgresAuthRepository accounts;
    private final PendingConsentDocuments consents;
    private final SignupTokens signupTokens;
    private final AccountSecrets secrets;
    private final FailureReporter failureReporter;
    private final Clock clock;

    AuthService(
            ProviderRegistry providers,
            AppleTokenClient appleTokens,
            KakaoTokenClient kakaoTokens,
            KakaoUserClient kakaoUsers,
            NaverTokenClient naverTokens,
            PostgresAuthRepository accounts,
            PendingConsentDocuments consents,
            SignupTokens signupTokens,
            AccountSecrets secrets,
            FailureReporter failureReporter,
            Clock clock) {
        this.providers = providers;
        this.appleTokens = appleTokens;
        this.kakaoTokens = kakaoTokens;
        this.kakaoUsers = kakaoUsers;
        this.naverTokens = naverTokens;
        this.accounts = accounts;
        this.consents = consents;
        this.signupTokens = signupTokens;
        this.secrets = secrets;
        this.failureReporter = failureReporter;
        this.clock = clock;
    }

    private static final SecureRandom GUEST_UIDS = new SecureRandom();

    /** 운영에서 켜 둔 간편 로그인 제공자. 앱이 이 목록으로 로그인 버튼을 그린다. */
    public List<String> enabledProviders() {
        return providers.enabledProviders();
    }

    /**
     * 제공자가 준 자격 값을 확인하고 계정을 찾는다. <b>계정을 만들지는 않는다.</b>
     *
     * <p>계정을 찾는 순서가 계약이다 — ① 제공자와 제공자 ID 로 찾고(애플은 팀 이전의 이전용 ID 로도 찾는다), ② 없으면 제공자가
     * <b>검증했다고 알린</b> 이메일로 이미 있는 계정에 새 신원을 붙이고, ③ 그것도 없으면 처음 온
     * 신원이다. 이메일이 검증되지 않았는데 같은 주소의 계정이 있으면 409 다(그러지 않으면 검증 안 된
     * 주소를 대는 것만으로 남의 계정에 들어간다).
     *
     * <p>③에서는 아무 행도 만들지 않고 {@link SignupTokens 가입 토큰}과 현재 판 동의 문서만
     * 돌려준다. 계정은 {@link #signup 가입 제출}이 통과한 순간에 생긴다 — 동의 화면에서 나가면
     * 서버에 아무것도 남지 않는다.
     *
     * <p><b>서버가 제공자에 묻는 자리는 처음 온 신원에만 있다</b> — 카카오의 이메일 검증 여부(사용자
     * 정보 API)와 애플 authorization code 교환이다. 그것이 답하지 않으면 502 이고 아무 행도 없다.
     * ①에서 찾아지는 기존 회원은 묻지 않고 로그인된다. 네이버와 웹의 카카오는 예외다: ID 토큰을 서버가 코드
     * 교환으로 얻으므로 그 제공자의 무응답은 기존 회원에게도 502 다(앱의 카카오는 앱이 ID 토큰을 가져온다).
     */
    public LoginOutcome login(String rawProvider, LoginCredentials credentials) {
        String provider = rawProvider.strip().toLowerCase(Locale.ROOT);
        // 꺼 둔 제공자에는 코드 교환 같은 바깥 호출을 하지 않는다. 그래서 자격 값을 보기 전에 가른다.
        translated(() -> {
            providers.requireEnabled(provider);
            return null;
        });
        // 애플 토큰은 탈퇴 때 폐기 API 에 쓴다(App Store 필수). 코드는 5분 동안 한 번만 쓸 수 있어
        // 동의 화면을 기다리지 않고 로그인 요청에서 받는다.
        refuseIf("apple".equals(provider) && isBlank(credentials.authorizationCode()),
                422, "authorization_code_required");
        // 네이버만 ID 토큰을 서버가 코드 교환으로 얻는다(결정 I-5). 그래서 네이버가 답하지 않으면 기존
        // 회원도 로그인하지 못한다 — 다른 제공자의 "장애는 처음 온 사람에게만 닿는다"의 예외다.
        NaverTokenClient.NaverGrant naverGrant = "naver".equals(provider) ? exchangeNaverCode(credentials) : null;
        // 웹의 카카오는 앱과 달리 SDK 가 없어 ID 토큰 대신 인가 코드를 낸다(SOMA-1448). ID 토큰이 오면 앱 경로 그대로다.
        String kakaoWebIdToken = "kakao".equals(provider) && credentials.idToken() == null
                ? exchangeKakaoCode(credentials)
                : null;
        ProviderIdentity identity = kakaoWebIdToken != null
                ? translated(() -> providers.verifyExchanged(provider, kakaoWebIdToken))
                : verify(provider, naverGrant == null ? credentials.idToken() : naverGrant.idToken());
        String email = EmailAddress.normalize(identity.email());

        AuthenticatedUser user = accounts.findByIdentity(provider, identity.providerUid());
        boolean adopted = false;
        if (user == null && "apple".equals(provider) && identity.transferSub() != null) {
            // 애플 팀 이전(SOMA-1245) 뒤 아직 옮기지 않은 사람이다. 보내는 팀이 받아 둔 이전용 ID 로 기존 신원을 찾으면 그
            // 신원의 제공자 ID 를 새 sub 로 바꾸고 기존 회원으로 로그인시킨다. 못 찾으면 아래 처음 온 신원의 길 그대로다.
            user = accounts.adoptTransferredAppleIdentity(
                    identity.transferSub(), identity.providerUid(), clock.instant());
            adopted = user != null;
        }
        String verifiedEmail;
        if (user != null) {
            // ① 제공자 ID 로 찾아지는 기존 회원은 이메일 검증 확인이 필요 없다. 제공자에 묻지 않는다.
            verifiedEmail = identity.emailVerified() ? email : null;
            keepProviderToken(provider, identity, credentials, naverGrant, adopted);
        } else {
            boolean emailVerified = emailVerified(provider, identity, email);
            verifiedEmail = emailVerified ? email : null;
            AuthenticatedUser sameEmail = email == null ? null : accounts.findByEmail(email);
            if (sameEmail != null && !emailVerified) {
                throw emailTaken(sameEmail);
            }
            // 이메일 겹침을 가른 뒤에 바꾼다 — 409 로 끝날 요청에 한 번뿐인 코드를 쓰지 않는다.
            String providerToken = providerToken(provider, identity, credentials, naverGrant);
            if (sameEmail != null) {
                user = attachToExisting(sameEmail, provider, identity, providerToken);
            } else {
                Instant now = clock.instant();
                return new LoginOutcome.SignupRequired(
                        signupTokens.issue(
                                new SignupTokens.SignupIdentity(
                                        provider, identity.providerUid(), verifiedEmail, providerToken),
                                now),
                        SignupTokens.TTL_SECONDS,
                        consents.currentDocuments());
            }
        }
        user.requireUsable();
        accounts.markIdentityUsed(provider, identity.providerUid(), clock.instant());
        // 이메일은 신원이 아니라 부가 정보다. 제공자에서 주소를 바꿔도 같은 계정이고 주소만 따라간다.
        if (verifiedEmail != null && !verifiedEmail.equals(user.email())) {
            accounts.updateEmailIfFree(user.id(), verifiedEmail);
            user = accounts.find(user.id());
            user.requireUsable();
        }
        return new LoginOutcome.SignedIn(user);
    }

    /**
     * 가입 제출 — 동의 화면의 "동의하고 계속하기". 계정·신원·동의 행을 한 번에 만든다.
     *
     * <p>결정의 확인이 계정 생성보다 <b>먼저</b>다. 빠진 결정이 있으면 어떤 행도 생기지 않는다.
     *
     * <p>같은 신원의 계정이 이미 있으면 그 계정을 돌려준다 — 같은 가입 토큰의 재시도(응답을 못 받은
     * 앱)이거나 동시에 온 두 제출 가운데 진 쪽이다. 어느 쪽이든 사용자에게는 실패가 아니다. 이때 광고 표시 값은
     * 보지 않는다 — 출처는 계정을 만든 제출의 것이다.
     *
     * @param utm 웹 가입에 함께 온 광고 표시 값. 없으면 {@code null}
     */
    public AuthenticatedUser signup(
            String signupToken, List<SignupDecision> decisions, boolean ageConfirmed, SignupUtm utm) {
        Instant now = clock.instant();
        SignupTokens.SignupIdentity identity;
        try {
            identity = signupTokens.decode(signupToken, now);
        } catch (SignupTokens.InvalidSignupToken invalid) {
            throw new ApiException(401, "invalid_signup_token", invalid);
        }
        AuthenticatedUser existing = accounts.findByIdentity(identity.provider(), identity.providerUid());
        if (existing != null) {
            existing.requireUsable();
            return existing;
        }
        List<AcceptedConsent> accepted = consents.acceptSignupDecisions(decisions);
        try {
            return accounts.createAccount(
                    new NewAccount(
                            identity.provider(),
                            identity.providerUid(),
                            identity.verifiedEmail(),
                            identity.providerToken() == null ? null : secrets.encrypt(identity.providerToken()),
                            accepted,
                            ageConfirmed,
                            utm),
                    now);
        } catch (DataIntegrityViolationException race) {
            AuthenticatedUser winner =
                    accounts.findByIdentity(identity.provider(), identity.providerUid());
            if (winner != null) {
                return winner;
            }
            // 로그인과 제출 사이에 같은 이메일의 계정이 생겼다. 로그인의 이메일 겹침과 같은 안내다.
            AuthenticatedUser sameEmail = identity.verifiedEmail() == null
                    ? null
                    : accounts.findByEmail(identity.verifiedEmail());
            if (sameEmail != null) {
                throw emailTaken(sameEmail);
            }
            throw race;
        }
    }

    public List<PendingConsent> pendingConsents(UUID userId) {
        return consents.pendingFor(userId);
    }

    /**
     * 웹 게스트를 만든다. 웹이 처음 보호 기능을 쓰려 할 때 부른다 — 랜딩·동의 문서·입시 정보만 보는 동안에는
     * 서버에 계정이 생기지 않는다. 토큰의 구조와 갱신·만료는 회원과 같다.
     */
    public AuthenticatedUser createGuest() {
        byte[] random = new byte[32];
        GUEST_UIDS.nextBytes(random);
        return accounts.createGuest(Base64.getUrlEncoder().withoutPadding().encodeToString(random));
    }

    /**
     * 제공자 쪽에서 연결이 끊겼다는 알림 — 그 신원 행만 지운다. 계정은 남는다.
     *
     * <p>모르는 신원이어도 같은 결과다. 우리가 탈퇴 때 직접 끊은 경우에도 이 알림이 오는데, 그때는
     * 신원이 이미 해시로 바뀌어 있어 찾아지지 않는다.
     */
    public void identityDisconnected(String provider, String providerUid) {
        accounts.removeIdentity(provider, providerUid);
    }

    private ProviderIdentity verify(String provider, String idToken) {
        return translated(() -> providers.verify(provider, idToken));
    }

    private String exchangeKakaoCode(LoginCredentials credentials) {
        return translated(() -> kakaoTokens.exchange(
                credentials.authorizationCode(), credentials.codeVerifier(), credentials.redirectUri()));
    }

    private NaverTokenClient.NaverGrant exchangeNaverCode(LoginCredentials credentials) {
        return translated(() -> naverTokens.exchange(
                credentials.authorizationCode(),
                credentials.codeVerifier(),
                credentials.redirectUri(),
                credentials.state()));
    }

    /** 제공자에 묻다가 난 실패를 응답의 오류 코드로 옮긴다. */
    private static <T> T translated(Supplier<T> provider) {
        try {
            return provider.get();
        } catch (UnsupportedProviderError unsupported) {
            // 모르는 제공자이거나 운영에서 꺼 둔 제공자다.
            throw new ApiException(400, "unsupported_provider", unsupported);
        } catch (InvalidIdentityToken invalid) {
            throw new ApiException(401, "invalid_provider_token", invalid);
        } catch (ProviderConfigurationError misconfigured) {
            throw ApiException.unexpected(503, "provider_not_configured", misconfigured);
        } catch (ProviderUnavailable unavailable) {
            // 제공자가 답하지 않는다. 계정은 만들어지지 않는다.
            throw ApiException.external(502, "provider_unavailable", unavailable);
        }
    }

    /**
     * 처음 온 신원의 이메일을 검증된 것으로 볼지. 구글·애플은 ID 토큰의 {@code email_verified} 다.
     * 카카오는 ID 토큰에 그 표시가 없어 사용자 정보 API 에 묻고, 네이버의 이메일은 검증된 것으로 보지 않는다.
     */
    private boolean emailVerified(String provider, ProviderIdentity identity, String email) {
        if (email == null) {
            return false;
        }
        if (!"kakao".equals(provider)) {
            return identity.emailVerified();
        }
        return translated(() -> kakaoUsers.emailVerified(identity.providerUid(), email));
    }

    /** 처음 온 신원이 탈퇴 때 제공자 쪽 연결을 끊는 데 쓸 토큰. 애플과 네이버에만 있다. */
    private String providerToken(
            String provider,
            ProviderIdentity identity,
            LoginCredentials credentials,
            NaverTokenClient.NaverGrant naverGrant) {
        if (naverGrant != null) {
            return naverGrant.refreshToken();
        }
        if (!"apple".equals(provider)) {
            return null;
        }
        return translated(() -> appleTokens.exchange(credentials.authorizationCode(), identity.audience()));
    }

    /**
     * 기존 회원의 토큰을 최신으로 둔다. 네이버는 로그인마다 새 refresh token 이 온다. 애플은 토큰이
     * 없을 때만(0.1.0 이전에 가입한 회원) 이번 코드를 바꿔 채운다 — <b>실패해도 로그인은 된다.</b>
     * 기존 회원의 로그인은 애플의 장애와 무관해야 한다.
     *
     * <p>{@code transferred} 는 이번 로그인에서 애플 팀 이전으로 옮겨 온 신원이다(SOMA-1245). 그 토큰은 보내는 팀이 발급한
     * 것이라 받는 팀 키로는 폐기하지 못할 수 있어, 이번 코드로 받는 팀의 토큰을 받아 바꾼다.
     */
    private void keepProviderToken(
            String provider,
            ProviderIdentity identity,
            LoginCredentials credentials,
            NaverTokenClient.NaverGrant naverGrant,
            boolean transferred) {
        if (naverGrant != null) {
            if (naverGrant.refreshToken() != null) {
                accounts.storeProviderToken(
                        provider, identity.providerUid(), secrets.encrypt(naverGrant.refreshToken()));
            }
            return;
        }
        if (!"apple".equals(provider)
                || !(transferred || accounts.lacksProviderToken(provider, identity.providerUid()))) {
            return;
        }
        try {
            String grant = appleTokens.exchange(credentials.authorizationCode(), identity.audience());
            accounts.storeProviderToken(provider, identity.providerUid(), secrets.encrypt(grant));
        } catch (InvalidIdentityToken tolerated) {
            // 이미 쓰인 코드 같은 예상된 거절이다. 다음 로그인에서 다시 채운다.
        } catch (RuntimeException failure) {
            // 애플의 무응답(External Failure)도 여기로 온다. 로그인은 되지만 삼키지 않는다 — 계속 답하지
            // 않으면 탈퇴 때 폐기할 토큰이 영영 채워지지 않는데, 보고가 없으면 아무도 모른다 (ADR-025).
            failureReporter.report(failure, new FailureContext("AuthService.keepProviderToken"));
        }
    }

    /**
     * 같은 이메일의 계정에 이 신원을 붙인다. 이메일이 검증됐는지는 부르는 쪽이 이미 확인했다.
     *
     * <p>같은 신원으로 두 요청이 동시에 들어오면 하나는 유니크 제약에 걸린다. 그때는 진 쪽이
     * <b>다시 조회해</b> 이긴 쪽이 붙인 계정을 쓴다 — 경합을 오류로 내보내면 사용자에게는
     * 이유 없는 실패가 된다.
     */
    private AuthenticatedUser attachToExisting(
            AuthenticatedUser existing, String provider, ProviderIdentity identity, String providerToken) {
        try {
            accounts.linkIdentity(
                    existing.id(),
                    provider,
                    identity.providerUid(),
                    providerToken == null ? null : secrets.encrypt(providerToken));
            return existing;
        } catch (DataIntegrityViolationException | IdentityAlreadyLinkedError race) {
            AuthenticatedUser winner = accounts.findByIdentity(provider, identity.providerUid());
            if (winner == null) {
                throw race;
            }
            return winner;
        }
    }

    /** "이미 OO로 가입한 이메일이에요" — 기존 계정의 제공자 이름을 함께 싣는다. */
    private ApiException emailTaken(AuthenticatedUser existing) {
        return new ApiException(409, "account_exists_with_different_provider")
                .with("providers", accounts.providersOf(existing.id()));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** 로그인의 두 갈래. 어느 쪽이든 응답은 200 이고 본문의 {@code result} 로 가른다. */
    public sealed interface LoginOutcome {

        /** 이미 있는 계정. */
        record SignedIn(AuthenticatedUser user) implements LoginOutcome {
        }

        /** 처음 온 신원 — 아직 아무 행도 없다. */
        record SignupRequired(
                String signupToken,
                long expiresIn,
                List<PendingConsent> documents) implements LoginOutcome {
        }
    }
}
