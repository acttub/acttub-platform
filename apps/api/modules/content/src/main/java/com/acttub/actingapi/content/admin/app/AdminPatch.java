package com.acttub.actingapi.content.admin.app;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.acttub.actingapi.platform.web.ApiValidationException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.node.ObjectNode;

/**
 * 운영자가 보낸 칸만 바꾸는 부분 수정. {@code F} 는 요청 본문의 칸을 적은 레코드다. 422 본문의 모양은 운영 경로가 모두 같다.
 */
public final class AdminPatch<F> {

    private final ObjectMapper mapper;
    private final Class<F> type;
    private final Set<String> fields;

    public AdminPatch(ObjectMapper mapper, Class<F> type) {
        this.mapper = mapper;
        this.type = type;
        var snakeCase = new PropertyNamingStrategies.SnakeCaseStrategy() {
            String of(String name) {
                return translate(name);
            }
        };
        this.fields = Arrays.stream(type.getRecordComponents())
                .map(component -> snakeCase.of(component.getName()))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** 보낸 칸. 객체가 아니거나 모르는 칸이 있으면 422 다. */
    public ObjectNode changes(JsonNode body) {
        ObjectNode changes = object(body);
        requireKnown(changes);
        return changes;
    }

    /** 본문의 사본. 레코드에 없는 칸을 따로 받는 경로는 이것에서 그 칸을 뺀 뒤 {@link #requireKnown} 을 부른다. */
    public ObjectNode object(JsonNode body) {
        if (!(body instanceof ObjectNode patch)) {
            throw ApiValidationException.valueError(List.<Object>of("body"), "Value error, body must be an object",
                    mapper.convertValue(body, Object.class));
        }
        return patch.deepCopy();
    }

    public void requireKnown(ObjectNode changes) {
        for (String name : changes.propertyNames()) {
            if (!fields.contains(name)) {
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("type", "extra_forbidden");
                error.put("loc", List.of("body", name));
                error.put("msg", "Extra inputs are not permitted");
                error.put("input", mapper.convertValue(changes.get(name), Object.class));
                throw new ApiValidationException(List.of(error));
            }
        }
    }

    /** 지금 값 위에 보낸 칸을 얹는다. 칸의 형태가 틀리면 그 칸을 가리키는 422 다. */
    public F merge(F current, ObjectNode changes) {
        ObjectNode merged = mapper.valueToTree(current);
        merged.setAll(changes);
        try {
            return mapper.treeToValue(merged, type);
        } catch (DatabindException invalid) {
            String field = invalid.getPath().isEmpty() ? null : invalid.getPath().getFirst().getPropertyName();
            throw ApiValidationException.valueError(
                    field == null ? List.<Object>of("body") : List.<Object>of("body", field),
                    "Value error, invalid value", field == null ? null : mapper.convertValue(changes.get(field), Object.class));
        } catch (JacksonException invalid) {
            throw ApiValidationException.valueError(List.<Object>of("body"), "Value error, invalid body", null);
        }
    }
}
