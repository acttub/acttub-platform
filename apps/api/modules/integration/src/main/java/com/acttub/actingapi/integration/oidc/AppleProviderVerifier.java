package com.acttub.actingapi.integration.oidc;
import java.util.*; import org.springframework.beans.factory.annotation.*; import org.springframework.security.oauth2.core.*; import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm; import org.springframework.security.oauth2.jwt.*; import org.springframework.stereotype.Component;
@Component public class AppleProviderVerifier implements ProviderVerifier {
    public static final String APP_CLIENT_ID="com.acttub.app",ISSUER="https://appleid.apple.com",JWKS="https://appleid.apple.com/auth/keys";
    /** 받아들이는 {@code aud}. 앱과 웹이 저마다의 Client ID 로 로그인을 시작한다. */
    static final List<String> CLIENT_IDS=List.of(APP_CLIENT_ID,"com.acttub.web");
    private final JwtDecoder decoder;
    @Autowired public AppleProviderVerifier(){this(decoder());}
    public AppleProviderVerifier(JwtDecoder decoder){this.decoder=decoder;}
    public String provider(){return "apple";} public ProviderIdentity verify(String token){try{return OidcClaims.identity(decoder.decode(token),"apple");}catch(JwtException e){throw new InvalidIdentityToken("invalid apple id_token",e);}}
    static JwtDecoder decoder(){NimbusJwtDecoder value=NimbusJwtDecoder.withJwkSetUri(JWKS).jwsAlgorithm(SignatureAlgorithm.RS256).build();value.setJwtValidator(validator());return value;}
    static OAuth2TokenValidator<Jwt> validator(){return new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(ISSUER),jwt->jwt.getAudience().stream().anyMatch(CLIENT_IDS::contains)?OAuth2TokenValidatorResult.success():OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token","invalid audience",null)));}
}
