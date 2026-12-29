package com.acttub.actingapi.content.admin.adapter.web;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.acttub.actingapi.platform.web.ApiValidationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

/** 운영 조회 컨트롤러가 함께 쓰는 질의 값 검증과 응답 모양. 422 본문의 모양이 곧 계약이다. */
final class AdminQueries {

    private static final Pattern ACTOR = Pattern.compile("[0-9a-f]{8}");
    private static final int MAX_ACTORS = 100;

    private AdminQueries() {
    }

    static <T> ResponseEntity<T> privateNoStore(T body) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(body);
    }

    /** 비었거나 없으면 빈 목록. 형식이 하나라도 틀리면 422 — SQL 에는 검증된 값만 간다. */
    static List<String> parseActors(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> actors = Arrays.stream(raw.split(","))
                .map(value -> value.strip().toLowerCase(Locale.ROOT))
                .filter(value -> !value.isEmpty())
                .distinct()
                .toList();
        if (actors.size() > MAX_ACTORS || actors.stream().anyMatch(value -> !ACTOR.matcher(value).matches())) {
            throw queryError("value_error", "exclude_actors",
                    "Value error, exclude_actors must be up to 100 comma-separated 8-digit lowercase hex pseudonyms",
                    raw, null);
        }
        return actors;
    }

    /** 1 이상 {@code maximum} 이하의 정수 질의 값. 못 읽거나 범위 밖이면 422 다. */
    static int bounded(String raw, String field, int maximum) {
        int value;
        try {
            value = Integer.parseInt(raw.strip());
        } catch (NumberFormatException exception) {
            throw queryError("int_parsing", field,
                    "Input should be a valid integer, unable to parse string as an integer", raw, null);
        }
        if (value < 1) {
            throw queryError("greater_than_equal", field, "Input should be greater than or equal to 1",
                    Integer.toString(value), Map.of("ge", 1));
        }
        if (value > maximum) {
            throw queryError("less_than_equal", field, "Input should be less than or equal to " + maximum,
                    Integer.toString(value), Map.of("le", maximum));
        }
        return value;
    }

    /** pydantic 모양의 질의 오류 하나. 키 순서가 곧 본문이고, {@code ctx} 가 없는 종류는 키째 뺀다. */
    static ApiValidationException queryError(
            String type,
            String field,
            String message,
            String input,
            Map<String, Object> context) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("type", type);
        error.put("loc", List.of("query", field));
        error.put("msg", message);
        error.put("input", input);
        if (context != null) {
            error.put("ctx", context);
        }
        return new ApiValidationException(List.of(error));
    }
}
