package com.acttub.actingapi.content.appconfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.acttub.actingapi.platform.resource.AppResources;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 앱 설정(SOMA-939)의 조립. 기동할 때 한 번 읽는다 — 값을 바꾸면 api 를 다시 띄운다.
 *
 * <p>기본 파일(resources {@code app-config/defaults.json}) 위에 {@code APP_CONFIG_FILE}(서버의 JSON 파일 경로, 없으면 기본만)을
 * 칸 단위로 덮는다. 덮을 파일을 못 읽거나 모양이 틀리면 기본값으로 서고 경고만 남긴다 — 설정 실수로 api 가 안 뜨면 안 된다.
 */
@Component
class AppConfigConfiguration {
    private static final Logger log = LoggerFactory.getLogger(AppConfigConfiguration.class);
    static final String DEFAULTS = "/app-config/defaults.json";

    /** 서버가 이미 막는 규칙. 각 도메인 규칙(LineMatch·ChallengeRules·CocreateRules)과 같은지는 AppConfigConfigurationTest 가 잠근다. */
    static final AppConfig.ServerRules RULES = new AppConfig.ServerRules(0.72, 60, List.of(7, 14),
            List.of("설렘", "분노", "슬픔", "긴장", "서운함", "담담함"),
            List.of("Excitement", "Anger", "Sadness", "Nervousness", "Hurt", "Calm"));

    private final AppConfig config;

    AppConfigConfiguration(@Value("${APP_CONFIG_FILE:}") String overrideFile) {
        ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults()
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .build();
        JsonNode defaultsNode = mapper.readTree(AppResources.open(DEFAULTS));
        AppConfig defaults = mapper.treeToValue(defaultsNode, AppConfig.class);
        AppConfig merged = defaults;
        if (overrideFile != null && !overrideFile.isBlank()) {
            try {
                JsonNode override = mapper.readTree(Files.readString(Path.of(overrideFile)));
                merged = mapper.treeToValue(merge(defaultsNode.deepCopy(), override), AppConfig.class);
            } catch (IOException | IllegalArgumentException | JacksonException e) {
                log.warn("app_config_override_ignored file={} reason={}", overrideFile, e.getMessage());
            }
        }
        config = AppConfig.validated(merged, defaults, RULES);
    }

    AppConfig appConfig() {
        return config;
    }

    /** 객체는 칸마다 합치고, 그 밖(숫자·글·목록)은 덮을 쪽 값으로 바꾼다. */
    static JsonNode merge(JsonNode base, JsonNode override) {
        if (!(base instanceof ObjectNode target) || override == null || !override.isObject()) return override;
        for (Map.Entry<String, JsonNode> field : override.properties()) {
            JsonNode current = target.get(field.getKey());
            target.set(field.getKey(), current != null && current.isObject() ? merge(current, field.getValue()) : field.getValue());
        }
        return target;
    }
}
