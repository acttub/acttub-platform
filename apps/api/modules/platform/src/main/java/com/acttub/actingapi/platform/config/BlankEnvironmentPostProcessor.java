package com.acttub.actingapi.platform.config;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * 값이 빈 환경변수({@code KEY=})를 없는 것으로 읽는다. 기본값은 앱 코드에만 있고 서버의 {@code .env} 는 그대로 들어오므로, 빈 줄이
 * 빈 값으로 읽히면 숫자나 true·false 를 읽는 키는 기동이 죽고 글자를 읽는 키는 기본값이 아닌 빈 값으로 조용히 돈다.
 *
 * <p>끄거나 바꾸려면 값을 적는다. 빈 값으로 「기본값과 다른 뜻」을 나타낼 수 없다.
 */
public class BlankEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    private static final String SOURCE = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (environment.getPropertySources().get(SOURCE) instanceof SystemEnvironmentPropertySource variables) {
            environment.getPropertySources()
                    .replace(SOURCE, new SystemEnvironmentPropertySource(SOURCE, withoutBlanks(variables.getSource())));
        }
    }

    static Map<String, Object> withoutBlanks(Map<String, Object> values) {
        Map<String, Object> filled = new LinkedHashMap<>(values);
        filled.values().removeIf(value -> value.toString().isBlank());
        return filled;
    }

    @Override
    public int getOrder() {
        // Boot 가 같은 원천을 출처가 붙은 것으로 바꾸고 application.yml 을 읽기 전이다.
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
