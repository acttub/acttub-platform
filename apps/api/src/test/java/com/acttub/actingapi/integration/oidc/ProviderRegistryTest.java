package com.acttub.actingapi.integration.oidc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProviderRegistryTest {

    @Test
    @DisplayName("account.login: 모르는 제공자는 거절한다. 제공자 이름의 대소문자는 가리지 않는다")
    void unknownProvidersAreRejected() {
        ProviderRegistry registry = new ProviderRegistry(List.of(stub("google")));

        assertThat(registry.verify("GOOGLE", "token").providerUid()).isEqualTo("google-uid");
        assertThatThrownBy(() -> registry.verify("facebook", "token")).isInstanceOf(UnsupportedProviderError.class);
        assertThatThrownBy(() -> registry.requireSupported("facebook")).isInstanceOf(UnsupportedProviderError.class);
    }

    @Test
    @DisplayName("account.login: 개발용 제공자로 로그인할 수 있지만 로그인 버튼 목록에는 나오지 않는다")
    void theDevelopmentProviderIsNotListed() {
        ProviderRegistry registry = new ProviderRegistry(List.of(stub("google"), stub("development")));

        assertThat(registry.socialProviders()).containsExactly("google", "apple", "kakao", "naver");
        assertThat(registry.verify("development", "token").providerUid()).isEqualTo("development-uid");
    }

    private static ProviderVerifier stub(String provider) {
        return new ProviderVerifier() {
            @Override
            public String provider() {
                return provider;
            }

            @Override
            public ProviderIdentity verify(String idToken) {
                return new ProviderIdentity(provider + "-uid", null, false);
            }
        };
    }
}
