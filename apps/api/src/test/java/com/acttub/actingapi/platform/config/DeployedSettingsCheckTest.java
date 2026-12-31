package com.acttub.actingapi.platform.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class DeployedSettingsCheckTest {
    private static final String LONG = "0123456789abcdef0123456789abcdef";
    private static final String SHORT = LONG.substring(1);

    @Test
    @DisplayName("배포한 서버의 토큰 열쇠와 운영 토큰이 32바이트보다 짧으면 이름만 보고한다")
    void shortSecretsAreReportedByName() {
        RecordingFailureReporter failures = check(Map.of(
                "SITE_URL", "https://dev.acttub.com", "JWT_SECRET", SHORT, "ADMIN_OPS_TOKEN", SHORT));

        assertThat(failures.reports()).extracting(report -> report.context())
                .containsExactly("DeployedSettingsCheck.JWT_SECRET", "DeployedSettingsCheck.ADMIN_OPS_TOKEN");
        assertThat(failures.reports()).allSatisfy(report ->
                assertThat(report.failure().getMessage()).contains("32 bytes").doesNotContain(SHORT));
    }

    @Test
    @DisplayName("운영 주소에서 개발용 로그인 제공자를 켜 두면 보고한다. dev 에서는 켜는 것이 맞다")
    void theDevelopmentProviderIsReportedOnlyInProduction() {
        for (String on : List.of("1", "true", "TRUE")) {
            assertThat(check(Map.of("SITE_URL", "https://acttub.com", "DEVELOPMENT_AUTH_PROVIDER", on)).reports())
                    .extracting(report -> report.context()).containsExactly("DeployedSettingsCheck.DEVELOPMENT_AUTH_PROVIDER");
        }
        assertThat(check(Map.of("SITE_URL", "https://dev.acttub.com", "DEVELOPMENT_AUTH_PROVIDER", "1")).reports()).isEmpty();
        assertThat(check(Map.of("SITE_URL", "https://acttub.com", "DEVELOPMENT_AUTH_PROVIDER", "0")).reports()).isEmpty();
    }

    @Test
    @DisplayName("값이 충분하거나 배포한 서버가 아니면(로컬·테스트) 아무것도 보고하지 않는다")
    void nothingIsReportedOtherwise() {
        assertThat(check(Map.of("SITE_URL", "https://acttub.com", "JWT_SECRET", LONG, "ADMIN_OPS_TOKEN", LONG)).reports()).isEmpty();
        assertThat(check(Map.of("SITE_URL", "https://acttub.com", "JWT_SECRET", LONG)).reports()).isEmpty();
        assertThat(check(Map.of("JWT_SECRET", SHORT, "ADMIN_OPS_TOKEN", SHORT, "DEVELOPMENT_AUTH_PROVIDER", "1")).reports()).isEmpty();
    }

    private static RecordingFailureReporter check(Map<String, String> settings) {
        MockEnvironment environment = new MockEnvironment();
        settings.forEach(environment::setProperty);
        RecordingFailureReporter failures = new RecordingFailureReporter();
        new DeployedSettingsCheck(environment, failures).run(null);
        return failures;
    }
}
