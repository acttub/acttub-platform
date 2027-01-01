package com.acttub.actingapi.integration.oidc;

/**
 * 카카오 토큰 API 의 웹 로그인용 코드 교환(SOMA-1448). 앱은 카카오 SDK 가 준 ID 토큰을 서버에 넘기지만 웹에는 SDK 가 없어
 * 네이버처럼 서버가 인가 코드를 교환한다. 카카오 토큰은 저장하지 않는다 — 탈퇴 때 연결 끊기는 어드민 키로 한다.
 */
public interface KakaoTokenClient {

    /**
     * authorization code 를 ID 토큰으로 바꾼다. 코드는 한 번만 쓸 수 있다.
     *
     * @param codeVerifier 웹이 인가 요청에 쓴 PKCE 값
     * @param redirectUri 웹이 인가 요청에 쓴 값(카카오가 토큰 요청에도 같은 값을 요구한다)
     * @return 아직 검증하지 않은 ID 토큰. {@link KakaoProviderVerifier#verifyExchanged} 가 검증한다
     * @throws InvalidIdentityToken 코드·verifier 가 잘못됐거나 이미 쓰였다
     * @throws ProviderConfigurationError 웹 키·시크릿이 없거나 카카오가 그것을 거절했다
     * @throws ProviderUnavailable 카카오가 답하지 않거나 ID 토큰 없이 답했다
     */
    String exchange(String authorizationCode, String codeVerifier, String redirectUri);
}
