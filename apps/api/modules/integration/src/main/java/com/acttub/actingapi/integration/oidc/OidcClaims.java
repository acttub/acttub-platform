package com.acttub.actingapi.integration.oidc;
import org.springframework.security.oauth2.jwt.Jwt;
final class OidcClaims {private OidcClaims(){} static ProviderIdentity identity(Jwt jwt,String provider){Object sub=jwt.getClaims().get("sub");if(!(sub instanceof String value)||value.isEmpty())throw new InvalidIdentityToken(provider+" id_token is missing sub");Object rawEmail=jwt.getClaims().get("email");String email=rawEmail instanceof String s&&!s.isEmpty()?s:null;Object rawVerified=jwt.getClaims().getOrDefault("email_verified",false);boolean verified=Boolean.TRUE.equals(rawVerified)||(rawVerified instanceof String s&&s.equalsIgnoreCase("true"));String audience=jwt.getAudience()==null||jwt.getAudience().isEmpty()?null:jwt.getAudience().getFirst();
// 애플 팀 이전(SOMA-1245): 아직 옮겨지지 않은 사용자의 토큰에 보내는 팀이 받은 이전용 ID 가 함께 온다.
Object rawTransfer=jwt.getClaims().get("transfer_sub");String transferSub=rawTransfer instanceof String t&&!t.isEmpty()?t:null;
return new ProviderIdentity(value,email,verified,audience,transferSub);}}
