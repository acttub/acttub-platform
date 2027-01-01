package com.acttub.actingapi.integration.oidc;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression; import org.springframework.stereotype.Component;
/** 비밀번호도 서명도 없이 이름만으로 로그인하는 개발용 제공자. 운영 주소로 뜬 서버에는 켜 두어도 서지 않는다(기록은 {@code DeployedSettingsCheck}). */
@Component @ConditionalOnExpression("('${DEVELOPMENT_AUTH_PROVIDER:}'.equalsIgnoreCase('true') || '${DEVELOPMENT_AUTH_PROVIDER:}' == '1')"
        + " && !'${SITE_URL:}'.startsWith('https://acttub.com')")
public class DevelopmentProviderVerifier implements ProviderVerifier {public String provider(){return "development";} public ProviderIdentity verify(String raw){String token=raw.strip();if(token.isEmpty())throw new InvalidIdentityToken("development id_token is empty");int i=token.indexOf(':');return i<0?new ProviderIdentity(token,null,false):new ProviderIdentity(token.substring(0,i),token.substring(i+1),false);}}
