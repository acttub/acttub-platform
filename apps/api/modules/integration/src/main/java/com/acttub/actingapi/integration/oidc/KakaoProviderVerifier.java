package com.acttub.actingapi.integration.oidc;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

/**
 * 카카오 OIDC ID 토큰 검증. 발급자·공개키 주소·서명 알고리즘은 카카오 공식 문서의 값이다
 * (developers.kakao.com › 카카오 로그인 › REST API › OIDC, 메타데이터
 * {@code https://kauth.kakao.com/.well-known/openid-configuration}).
 *
 * <p>{@code aud} 는 로그인을 시작할 때 쓴 앱 키다. iOS·안드로이드 앱은 네이티브 앱 키를 쓰므로
 * {@code KAKAO_OAUTH_CLIENT_ID} 에 그 키를 둔다(쉼표로 여럿). 웹 로그인(SOMA-1448)은 서버가 REST API 키로 코드를 교환해
 * 받으므로 {@code KAKAO_WEB_CLIENT_ID} 도 청중으로 받는다. 같은 카카오 앱의 키는 회원번호({@code sub})가 같다.
 * 두 설정은 따로 "설정 안 됨"이다 — 앱 경로는 네이티브 키가, 웹 경로({@link #verifyExchanged})는 웹 키가 있어야 한다.
 *
 * <p>⚠ 카카오 ID 토큰에는 {@code email_verified} 가 없다. 그래서 여기서 나온 신원의 이메일은 언제나
 * "검증 안 됨"이고, 검증 여부는 처음 온 신원에 한해 {@link KakaoUserClient 사용자 정보 API}로 확인한다.
 */
@Component
public class KakaoProviderVerifier implements ProviderVerifier {
    public static final String ISSUER = "https://kauth.kakao.com";
    public static final String JWKS = "https://kauth.kakao.com/.well-known/jwks.json";

    private final List<String> nativeKeys;
    private final List<String> webKeys;
    private final JwtDecoder decoder;

    @Autowired
    public KakaoProviderVerifier(
            @Value("${KAKAO_OAUTH_CLIENT_ID:}") String ids, @Value("${KAKAO_WEB_CLIENT_ID:}") String webIds) {
        this(ids, webIds, decoder(ids, webIds));
    }

    public KakaoProviderVerifier(String ids) {
        this(ids, "");
    }

    public KakaoProviderVerifier(String ids, JwtDecoder decoder) {
        this(ids, "", decoder);
    }

    public KakaoProviderVerifier(String ids, String webIds, JwtDecoder decoder) {
        this.nativeKeys = audiences(ids);
        this.webKeys = audiences(webIds);
        this.decoder = decoder;
    }

    @Override
    public String provider() {
        return "kakao";
    }

    @Override
    public ProviderIdentity verify(String token) {
        if (nativeKeys.isEmpty() || decoder == null) {
            throw new ProviderConfigurationError("KAKAO_OAUTH_CLIENT_ID not configured");
        }
        return decode(token);
    }

    @Override
    public ProviderIdentity verifyExchanged(String token) {
        if (webKeys.isEmpty() || decoder == null) {
            throw new ProviderConfigurationError("KAKAO_WEB_CLIENT_ID not configured");
        }
        return decode(token);
    }

    private ProviderIdentity decode(String token) {
        try {
            ProviderIdentity identity = OidcClaims.identity(decoder.decode(token), "kakao");
            return new ProviderIdentity(identity.providerUid(), identity.email(), false, identity.audience());
        } catch (JwtException e) {
            throw new InvalidIdentityToken("invalid kakao id_token", e);
        }
    }

    private static JwtDecoder decoder(String ids, String webIds) {
        List<String> all = Stream.concat(audiences(ids).stream(), audiences(webIds).stream()).toList();
        return all.isEmpty() ? null : decoder(String.join(",", all));
    }

    static JwtDecoder decoder(String ids) {
        NimbusJwtDecoder value = NimbusJwtDecoder.withJwkSetUri(JWKS)
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();
        value.setJwtValidator(validator(ids));
        return value;
    }

    static OAuth2TokenValidator<Jwt> validator(String ids) {
        List<String> audiences = audiences(ids);
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(ISSUER),
                jwt -> jwt.getAudience().stream().anyMatch(audiences::contains)
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(
                                new OAuth2Error("invalid_token", "invalid audience", null)));
    }

    private static List<String> audiences(String ids) {
        return ids == null
                ? List.of()
                : Arrays.stream(ids.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }
}
