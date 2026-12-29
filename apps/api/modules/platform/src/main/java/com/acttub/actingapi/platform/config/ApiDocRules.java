package com.acttub.actingapi.platform.config;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import com.acttub.actingapi.platform.web.ValidationErrors;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.method.HandlerMethod;

/**
 * API 문서에서 규칙으로 정해지는 칸을 채운다. 컨트롤러에는 규칙과 다른 것만 표시로 적는다.
 *
 * <ul>
 *   <li>자바 메서드 이름과 주소로 작업 이름을 만든다. {@code getEntry} + {@code GET /v2/entries/{id}} →
 *       {@code get_entry_v2_entries__id__get}, 제목은 {@code Get Entry}.</li>
 *   <li>로그인은 필요한 것이 기본이다. 열린 주소에는 {@code @SecurityRequirements} 를 붙인다.</li>
 *   <li>응답 글은 {@code Successful Response} 이고, 본문을 받는 주소에는 422 가 있다.</li>
 * </ul>
 */
@Component
class ApiDocRules implements OperationCustomizer {
    /** 챌린지의 응답 설명과 이 세 묶음의 422 표시는 컨트롤러의 선언을 따른다. */
    private static final String CHALLENGES = "v2-challenges";
    private static final Set<String> WITHOUT_422 = Set.of(CHALLENGES, "v2-messages", "admin");

    @Override
    public Operation customize(Operation operation, HandlerMethod handler) {
        var method = handler.getMethod();
        var route = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        String path = path(AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), RequestMapping.class))
                + path(route);
        String name = snake(method.getName());
        var written = method.getAnnotation(io.swagger.v3.oas.annotations.Operation.class);
        if (written == null || written.operationId().isEmpty()) {
            String verb = route.method()[0].name().toLowerCase(Locale.ROOT);
            operation.setOperationId(name + path.replaceAll("\\W", "_") + "_" + verb);
        }
        if (operation.getSummary() == null) {
            operation.setSummary(Arrays.stream(name.split("_")).map(word -> word.substring(0, 1).toUpperCase(Locale.ROOT)
                    + word.substring(1)).collect(Collectors.joining(" ")));
        }
        boolean admin = path.startsWith("/v2/admin");
        if (admin) {
            operation.setTags(List.of("admin"));
        }
        operation.setSecurity(admin || method.isAnnotationPresent(SecurityRequirements.class) ? null
                : List.of(new SecurityRequirement().addList("HTTPBearer")));
        String tag = operation.getTags().getFirst();
        if (!tag.equals(CHALLENGES)) {
            nameResponses(operation, method);
        }
        var marked = method.getAnnotation(ValidationErrors.class);
        boolean body = Arrays.stream(method.getParameters()).anyMatch(p -> p.isAnnotationPresent(RequestBody.class));
        boolean validationError = marked != null ? marked.value() : body && !WITHOUT_422.contains(tag);
        if (validationError && !operation.getResponses().containsKey("422")) {
            operation.getResponses().addApiResponse("422", new ApiResponse().description("Validation Error")
                    .content(new Content().addMediaType("application/json", new MediaType()
                            .schema(new Schema<>().$ref("#/components/schemas/HTTPValidationError")))));
        }
        return operation;
    }

    private static void nameResponses(Operation operation, Method method) {
        var written = AnnotatedElementUtils.findMergedRepeatableAnnotations(method,
                io.swagger.v3.oas.annotations.responses.ApiResponse.class);
        operation.getResponses().forEach((code, response) -> {
            if (written.stream().noneMatch(one -> one.responseCode().equals(code))) {
                response.setDescription("Successful Response");
            }
        });
    }

    private static String path(RequestMapping mapping) {
        return mapping == null || mapping.path().length == 0 ? "" : mapping.path()[0];
    }

    private static String snake(String name) {
        return name.replaceAll("(?<=[a-z0-9])(?=[A-Z])", "_").toLowerCase(Locale.ROOT);
    }
}
