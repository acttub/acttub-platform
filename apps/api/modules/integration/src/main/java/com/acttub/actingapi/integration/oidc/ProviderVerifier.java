package com.acttub.actingapi.integration.oidc;

public interface ProviderVerifier {
    String provider();

    ProviderIdentity verify(String idToken);

    /**
     * 서버가 코드 교환으로 직접 받은 ID 토큰(웹 로그인)을 검증한다. 앱이 넘긴 토큰과 발급 경로가 달라 설정(앱 키·웹 키)이 따로인
     * 제공자만 다시 정의한다.
     */
    default ProviderIdentity verifyExchanged(String idToken) {
        return verify(idToken);
    }
}
