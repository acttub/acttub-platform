package com.acttub.actingapi.platform.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;

/** 실제 기동 순서로 본다 — 등록({@code spring.factories})과 순서가 틀려도 실패한다. */
class BlankEnvironmentPostProcessorTest {

    @Test
    @DisplayName("값이 빈 환경변수는 숫자·불리언·글자·없으면 켜지는 스위치 모두 기본값으로 뜬다")
    void blankVariablesFallBackToTheDefaults() {
        try (ConfigurableApplicationContext context = start(Map.of(
                "BLANK_PROBE_COUNT", "", "BLANK_PROBE_ON", "  ", "BLANK_PROBE_MODEL", "", "BLANK_PROBE_WORKER", ""))) {
            assertThat(context.getBean(Settings.class)).isEqualTo(new Settings(7, true, "default-model"));
            assertThat(context.containsBean("worker")).isTrue();
            assertThat(context.getEnvironment().containsProperty("BLANK_PROBE_COUNT")).isFalse();
        }
    }

    @Test
    @DisplayName("적어 둔 값은 0 과 false 도 그대로 읽는다")
    void writtenVariablesAreKept() {
        try (ConfigurableApplicationContext context = start(Map.of(
                "BLANK_PROBE_COUNT", "0", "BLANK_PROBE_ON", "false", "BLANK_PROBE_MODEL", "other", "BLANK_PROBE_WORKER", "false"))) {
            assertThat(context.getBean(Settings.class)).isEqualTo(new Settings(0, false, "other"));
            assertThat(context.containsBean("worker")).isFalse();
        }
    }

    private static ConfigurableApplicationContext start(Map<String, Object> variables) {
        StandardEnvironment environment = new StandardEnvironment() {
            @Override
            public Map<String, Object> getSystemEnvironment() {
                return variables;
            }
        };
        return new SpringApplicationBuilder(Probe.class)
                .web(WebApplicationType.NONE).environment(environment).logStartupInfo(false).run();
    }

    record Settings(int count, boolean on, String model) {
    }

    @Configuration(proxyBeanMethods = false)
    static class Probe {
        @Bean
        Settings settings(@Value("${BLANK_PROBE_COUNT:7}") int count, @Value("${BLANK_PROBE_ON:true}") boolean on,
                @Value("${BLANK_PROBE_MODEL:default-model}") String model) {
            return new Settings(count, on, model);
        }

        @Bean
        @ConditionalOnProperty(name = "BLANK_PROBE_WORKER", havingValue = "true", matchIfMissing = true)
        Object worker() {
            return new Object();
        }
    }
}
