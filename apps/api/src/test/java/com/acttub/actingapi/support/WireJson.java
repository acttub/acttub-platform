package com.acttub.actingapi.support;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/** 스프링 없이 주고받는 타입을 읽고 쓰는 변환기. 칸 이름 규칙은 application.yml 의 {@code property-naming-strategy} 와 같다. */
public final class WireJson {
    public static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .build();

    private WireJson() {
    }
}
