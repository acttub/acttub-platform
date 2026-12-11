package com.acttub.actingapi.integration.oidc;

import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

/**
 * 한 Apple 개발자 팀의 키로 만드는 client secret(ES256 JWT). 애플 문서 「Creating a client secret」:
 * {@code iss}=Team ID, {@code sub}=Client ID, {@code aud}=https://appleid.apple.com, 헤더 {@code kid}=Key ID.
 * 수명은 5분이면 충분하다. 토큰 API 와 사용자 이전 API(SOMA-1245)가 같이 쓴다.
 *
 * @param settingPrefix 세 값을 주는 환경변수의 앞부분({@code APPLE} → {@code APPLE_TEAM_ID}…). 설정이 빠졌을 때
 *        오류 메시지가 어느 키 셋인지 알린다
 */
record AppleClientSecret(String teamId, String keyId, String privateKeyPem, String settingPrefix) {
    private static final String AUDIENCE = "https://appleid.apple.com";
    private static final long TTL_SECONDS = 5 * 60;

    AppleClientSecret {
        teamId = teamId == null ? "" : teamId.strip();
        keyId = keyId == null ? "" : keyId.strip();
        privateKeyPem = privateKeyPem == null ? "" : privateKeyPem;
    }

    String sign(String clientId, Instant now) {
        if (teamId.isEmpty() || keyId.isEmpty() || privateKeyPem.isBlank()) {
            throw new ProviderConfigurationError(settingPrefix + "_TEAM_ID, " + settingPrefix + "_KEY_ID or "
                    + settingPrefix + "_PRIVATE_KEY not configured");
        }
        try {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(keyId).build(),
                    new JWTClaimsSet.Builder()
                            .issuer(teamId)
                            .issueTime(Date.from(now))
                            .expirationTime(Date.from(now.plusSeconds(TTL_SECONDS)))
                            .audience(AUDIENCE)
                            .subject(clientId)
                            .build());
            jwt.sign(new ECDSASigner(privateKey()));
            return jwt.serialize();
        } catch (Exception failure) {
            throw new ProviderConfigurationError(settingPrefix + "_PRIVATE_KEY cannot sign a client secret");
        }
    }

    /** 기본 {@code toString} 은 개인 키를 싣는다. 로그로 새지 않게 이름만 낸다. */
    @Override
    public String toString() {
        return "AppleClientSecret[" + settingPrefix + "]";
    }

    /** 환경변수에는 줄바꿈이 {@code \n} 두 글자로 들어오는 일이 흔하다. 머리말·꼬리말·공백을 걷어 낸다. */
    private ECPrivateKey privateKey() throws Exception {
        String base64 = privateKeyPem
                .replace("\\n", "\n")
                .replaceAll("-----[A-Z ]+-----", "")
                .replaceAll("\\s", "");
        return (ECPrivateKey) KeyFactory.getInstance("EC")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
    }
}
