package com.acttub.actingapi.account.auth;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.platform.web.CredentialField;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

final class AuthDtos {
    /** 가입 제출 하나에 싣는 결정의 수. 동의 문서 수보다 넉넉하다. */
    static final int DECISIONS_MAX = 50;

    private AuthDtos() {
    }

    /**
     * 제공자마다 내는 자격 값이 다르다 — 구글·카카오는 {@code id_token}, 애플은 {@code id_token} 과
     * {@code authorization_code}, 네이버는 {@code authorization_code}·{@code code_verifier}·
     * {@code redirect_uri}·{@code state}(서버가 교환한다). 웹의 카카오도 {@code id_token} 대신 {@code authorization_code}·
     * {@code code_verifier}·{@code redirect_uri} 를 내고 서버가 교환한다(앱은 그대로 {@code id_token}). 그래서 {@code provider} 말고는 칸 자체가
     * 선택이고, 제공자에 필요한 칸이 빠졌는지는 요청을 받는 자리와 서비스가 본다.
     *
     * <p>{@code state} 는 네이버의 토큰 발급이 요구하는 값이다(개발가이드 §3.5.6 "발급 때 필수"). 앱이
     * 인가 요청에 쓴 값을 그대로 보낸다. 없으면 서버가 난수를 채운다.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record LoginRequest(
            @NotNull String provider,
            @CredentialField String idToken,
            @CredentialField String authorizationCode,
            @CredentialField String codeVerifier,
            @CredentialField String redirectUri,
            @CredentialField String state) {
    }

    /** 켜져 있는 간편 로그인 제공자. 앱이 이 목록으로 로그인 버튼을 그린다. */
    record AuthProvidersResponse(List<String> providers) {
    }

    record SignupRequest(
            @NotNull @CredentialField String signupToken,
            @NotNull @Size(max = DECISIONS_MAX) List<@NotNull @Valid SignupDecisionInput> decisions,
            @Schema(description = "\"만 14세 이상이에요\" 확인. true면 확인 시각을 남긴다. 다음 단계에서 필수가 된다.")
            Boolean ageConfirmed,
            @Valid SignupUtmInput utm) {
    }

    /** 칸 이름은 주소의 {@code utm_*} 에서 앞 글자를 뺀 것이다. 못 쓰는 값이 와도 가입은 막지 않는다. */
    @Schema(name = "SignupUtm", description = """
                    웹 가입의 광고 표시 값(선택). 새 계정의 최초 유입 출처로 계정과 함께 저장한다. 값은 영문·숫자로
                    시작하고 영문·숫자·점·밑줄·하이픈만 쓴 1~64자다. 어긋난 칸은 비우고, source가 없거나
                    어긋나면 출처를 남기지 않는다. 어느 쪽이든 가입은 된다.""")
    record SignupUtmInput(
            @Schema(nullable = true, example = "instagram") String source,
            @Schema(nullable = true, example = "paid_social") String medium,
            @Schema(nullable = true) String campaign,
            @Schema(nullable = true) String content,
            @Schema(nullable = true) String term) {
    }

    @Schema(name = "SignupDecision")
    record SignupDecisionInput(
            @NotNull String documentId,
            @NotNull SignupAction action) {
    }

    /** 가입 때 문서마다 고르는 결정. 동의 결정 값({@code ConsentAction})과 같은 둘이다. */
    enum SignupAction {
        granted,
        declined
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RefreshRequest(@NotNull @CredentialField String refreshToken) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record LogoutRequest(@NotNull @CredentialField String refreshToken) {
    }

    record AuthUser(UUID id, @Schema(nullable = true) String email,
            @Schema(allowableValues = {"active", "deactivated"}) String status) {
    }

    /** 로그인은 어느 쪽이든 200 이다. 본문의 {@code result} 로 가른다. */
    @Schema(oneOf = {SignedInResponse.class, SignupRequiredResponse.class})
    sealed interface LoginResponse permits SignedInResponse, SignupRequiredResponse {
    }

    /** 이미 있는 계정, 그리고 가입 제출이 통과해 방금 생긴 계정. */
    record SignedInResponse(@Schema(allowableValues = "signed_in") String result, String accessToken,
            String refreshToken, String tokenType, long expiresIn, AuthUser user,
            List<PendingConsent> pendingConsents)
            implements LoginResponse {
    }

    /** 처음 온 신원. 아직 아무 행도 없고, 토큰 대신 가입 토큰과 현재 판 동의 문서를 받는다. */
    record SignupRequiredResponse(@Schema(allowableValues = "signup_required") String result, String signupToken,
            long expiresIn, List<PendingConsent> documents)
            implements LoginResponse {
    }

    /** 방금 만든 웹 게스트. {@code user.id} 에 웹이 나이 확인과 계측의 user_id 를 묶는다. */
    record GuestResponse(String accessToken, String refreshToken, String tokenType, long expiresIn, AuthUser user,
            @Schema(allowableValues = "guest") String accountType) {
    }

    record RefreshTokenResponse(String accessToken, String refreshToken, String tokenType, long expiresIn) {
    }

    /** 이메일 겹침 409. {@code detail} 옆에 기존 계정의 제공자 이름을 싣는 두 예외 가운데 하나다. */
    record AccountExistsError(@Schema(allowableValues = "account_exists_with_different_provider") String detail,
            List<String> providers) {
    }

    record ValidationError(List<Object> loc, String msg, String type, Object input, Map<String, Object> ctx) {
    }

    record HTTPValidationError(List<ValidationError> detail) {
    }
}
