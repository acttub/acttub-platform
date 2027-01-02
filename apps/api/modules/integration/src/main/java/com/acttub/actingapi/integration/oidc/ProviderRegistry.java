package com.acttub.actingapi.integration.oidc;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * 제공자 이름으로 검증기를 고른다. 모르는 제공자는 {@link UnsupportedProviderError}(400)이고, 아는 제공자인데 설정이 빠진 것은
 * 검증기가 {@link ProviderConfigurationError}(503)로 알린다 — 뒤는 운영 사고다.
 *
 * <p>개발용 제공자는 {@code DEVELOPMENT_AUTH_PROVIDER} 로 빈 자체가 생기고 사라지며, 로그인 버튼 목록에는 나오지 않는다.
 */
@Component
public class ProviderRegistry {
    /** 버튼 목록의 순서. 앱은 순서를 스스로 정하지만 응답은 늘 같은 순서로 준다. */
    private static final List<String> SOCIAL = List.of("google", "apple", "kakao", "naver");

    private final Map<String, ProviderVerifier> verifiers = new HashMap<>();

    public ProviderRegistry(List<ProviderVerifier> values) {
        values.forEach(verifier -> verifiers.put(verifier.provider(), verifier));
    }

    public ProviderIdentity verify(String provider, String token) {
        return verifier(provider).verify(token);
    }

    /**
     * 모르는 제공자면 던진다. 자격 값을 확인하기 <b>전에</b> 부른다 — 모르는 제공자에는 코드 교환 같은 바깥 호출을 하지 않는다.
     */
    public void requireSupported(String provider) {
        verifier(provider);
    }

    /** 간편 로그인 제공자. 앱이 이 목록으로 로그인 버튼을 그린다. */
    public List<String> socialProviders() {
        return SOCIAL;
    }

    private ProviderVerifier verifier(String provider) {
        ProviderVerifier verifier = verifiers.get(provider.toLowerCase(Locale.ROOT));
        if (verifier == null) {
            throw new UnsupportedProviderError("unsupported provider: " + provider);
        }
        return verifier;
    }
}
