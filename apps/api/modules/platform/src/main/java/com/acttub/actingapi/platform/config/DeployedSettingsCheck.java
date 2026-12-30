package com.acttub.actingapi.platform.config;

import java.nio.charset.StandardCharsets;

import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 배포한 서버가 켜질 때 위험한 설정을 오류로 보고한다. 서버는 그대로 뜬다 — 토큰 열쇠를 바꾸면 모두 로그아웃되고 그 값에서 나온 열쇠로
 * 암호화한 자료를 못 읽을 수 있어, 언제 바꿀지는 운영자가 정한다. 값은 보고에 싣지 않는다.
 *
 * <p>배포한 서버인지는 웹의 공개 주소({@code SITE_URL}, compose 의 필수 값)로 안다. 로컬과 테스트에는 없다.
 */
@Component
class DeployedSettingsCheck implements ApplicationRunner {
    /** 무작위 32바이트. {@code openssl rand -hex 32} 는 이보다 긴 64글자를 낸다. */
    private static final int SECRET_BYTES = 32;

    private final Environment settings;
    private final FailureReporter failures;

    DeployedSettingsCheck(Environment settings, FailureReporter failures) {
        this.settings = settings;
        this.failures = failures;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        String siteUrl = settings.getProperty("SITE_URL", "");
        if (siteUrl.isBlank()) {
            return;
        }
        for (String name : new String[] {"JWT_SECRET", "ADMIN_OPS_TOKEN"}) {
            String secret = settings.getProperty(name, "");
            if (!secret.isBlank() && secret.getBytes(StandardCharsets.UTF_8).length < SECRET_BYTES) {
                report(name, name + " is shorter than " + SECRET_BYTES + " bytes");
            }
        }
        String developmentProvider = settings.getProperty("DEVELOPMENT_AUTH_PROVIDER", "");
        if (siteUrl.startsWith("https://acttub.com")
                && (developmentProvider.equals("1") || developmentProvider.equalsIgnoreCase("true"))) {
            report("DEVELOPMENT_AUTH_PROVIDER", "DEVELOPMENT_AUTH_PROVIDER is on in production and was ignored");
        }
    }

    /** 이름마다 자리를 달리한다. 보고기는 같은 자리의 같은 예외를 한동안 하나로 묶는다. */
    private void report(String name, String what) {
        failures.report(new IllegalStateException(what), new FailureContext("DeployedSettingsCheck." + name));
    }
}
