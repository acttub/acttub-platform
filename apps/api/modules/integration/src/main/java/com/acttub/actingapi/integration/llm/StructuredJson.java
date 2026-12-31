package com.acttub.actingapi.integration.llm;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** 모델이 낸 JSON 을 엄격하게 읽는다. 뒤에 붙은 글과 겹친 키를 받지 않는다. */
public final class StructuredJson {
    public static final ObjectMapper MAPPER = JsonMapper.builderWithJackson2Defaults()
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    private StructuredJson() {
    }

    /**
     * 모델이 JSON 을 {@code ```json … ```} 로 감싸 보냈으면 벗긴다. 닫는 울타리를 빠뜨렸거나 그 뒤에 말을 덧붙였어도 벗긴다. 닫는
     * 울타리는 글의 끝이나 줄 머리에서만 찾는다 — JSON 문자열 안에는 줄바꿈이 그대로 오지 못해 값 속의 것과 섞이지 않는다.
     */
    public static String unfenced(String text) {
        if (text == null) return null;
        String body = text.strip();
        if (!body.startsWith("```")) return body;
        int start = 3;
        while (start < body.length() && Character.isLetter(body.charAt(start))) start++;
        int close = body.endsWith("```") ? body.length() - 3 : body.lastIndexOf("\n```");
        return body.substring(start, close < start ? body.length() : close).strip();
    }

    public static JsonNode parse(String text) {
        if (text == null || text.length() > 1_500_000) {
            throw new IllegalArgumentException("missing or oversized JSON output");
        }
        try {
            JsonNode value = MAPPER.readTree(text);
            if (value == null || !value.isObject()) {
                throw new IllegalArgumentException("JSON output must be an object");
            }
            return value;
        } catch (JacksonException error) {
            throw new IllegalArgumentException("invalid JSON output", error);
        }
    }
}
