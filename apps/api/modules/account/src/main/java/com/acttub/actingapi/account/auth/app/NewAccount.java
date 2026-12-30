package com.acttub.actingapi.account.auth.app;

import java.util.List;

/**
 * 가입 제출이 통과해 만들 계정.
 *
 * @param email 제공자가 검증한 이메일. 없으면 {@code null}(빈 문자열이 아니다)
 * @param providerTokenEncrypted 탈퇴 때 제공자 쪽 연결을 끊는 데 쓸 토큰의 암호문 — 애플 토큰이나 네이버 refresh token. 그
 *        밖의 제공자는 {@code null}
 * @param ageConfirmed "만 14세 이상이에요"를 확인했는가. 그러면 가입 시각을 확인 시각으로 남긴다
 * @param utm 웹 가입에 함께 온 광고 표시 값. 없으면 {@code null}
 */
public record NewAccount(
        String provider,
        String providerUid,
        String email,
        String providerTokenEncrypted,
        List<AcceptedConsent> consents,
        boolean ageConfirmed,
        SignupUtm utm) {
}
