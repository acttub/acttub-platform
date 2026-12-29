package com.acttub.actingapi.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.acttub.actingapi.platform.config.JacksonConfig;
import com.acttub.actingapi.platform.security.HandlerRoutes;
import com.acttub.actingapi.platform.security.PendingConsentGate;
import com.acttub.actingapi.support.ProductionClasses;
import tools.jackson.databind.annotation.JsonNaming;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.jsonFormatVisitors.JsonFormatVisitorWrapper;
import tools.jackson.databind.jsonFormatVisitors.JsonObjectFormatVisitor;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 응답에 실리는 필드 이름과 OpenAPI 문서(웹 타입 생성원)의 필드 이름이 같은지 본다(SOMA-1103).
 *
 * <p>실제 응답은 앱의 JSON 매퍼(Jackson 3)가, 문서는 springdoc 이 쓰는 swagger-core(Jackson 2, {@link SwaggerJackson3Bridge}
 * 를 거쳐)가 같은 DTO 주석을 각자 읽어 이름을 정한다. 둘이 어긋나면 웹이 생성한 타입과 실제 응답이 조용히 달라진다. 컨트롤러가 주고받는 모든 타입에서 두 쪽의
 * 이름 목록을 견준다. {@code OpenApiSnapshotIT} 는 문서가 커밋된 스냅샷과 같은지만 보므로 이 대조를 하지 않는다.
 */
@JsonTest
@Import(JacksonConfig.class)
class WireNameParityTest {

    @Autowired
    ObjectMapper mapper;

    @Test
    @DisplayName("컨트롤러가 주고받는 모든 DTO 에서 실제 응답의 필드 이름과 OpenAPI 스키마의 속성 이름이 같다")
    void responseNamesMatchDocumentedNames() throws Exception {
        List<Class<?>> named = wireTypes();
        assertThat(named).as("컨트롤러가 주고받는 타입을 찾았다").hasSizeGreaterThan(200);

        Map<String, List<String>> mismatches = new LinkedHashMap<>();
        for (Class<?> type : named) {
            List<String> runtime = runtimeNames(type);
            List<String> documented = documentedNames(type);
            if (!runtime.equals(documented)) {
                mismatches.put(type.getName(), List.of("응답 " + runtime, "문서 " + documented));
            }
        }
        assertThat(mismatches).isEmpty();
    }

    /** 컨트롤러가 받거나 돌려주는 record 와 그 칸을 따라가 만나는 record 모두. */
    private static List<Class<?>> wireTypes() {
        Set<Class<?>> types = new LinkedHashSet<>();
        for (var route : HandlerRoutes.all()) {
            var method = route.handler().getMethod();
            collect(method.getGenericReturnType(), types);
            Arrays.stream(method.getParameters())
                    .filter(parameter -> parameter.isAnnotationPresent(RequestBody.class))
                    .forEach(parameter -> collect(parameter.getParameterizedType(), types));
        }
        // 요청을 JsonNode 로 받는 관리자 경로, 중첩 JSON 과 동의 오류 본문도 놓치지 않는다.
        for (var type : ProductionClasses.get()) {
            if (type.isAnnotatedWith(JsonNaming.class)
                    || type.isAnnotatedWith(io.swagger.v3.oas.annotations.media.Schema.class)) {
                collect(type.reflect(), types);
            }
        }
        PydanticOpenApiCustomizer.NESTED_MODELS.forEach(model -> collect(model, types));
        collect(PendingConsentGate.Document.class, types);
        return types.stream().sorted(Comparator.comparing(Class::getName)).toList();
    }

    private static void collect(Type type, Set<Class<?>> types) {
        if (type instanceof ParameterizedType generic) {
            Arrays.stream(generic.getActualTypeArguments()).forEach(argument -> collect(argument, types));
        } else if (type instanceof Class<?> model) {
            if (model.isSealed() && model.isInterface()) {
                Arrays.stream(model.getPermittedSubclasses()).forEach(child -> collect(child, types));
            } else if (model.isRecord() && types.add(model)) {
                Arrays.stream(model.getRecordComponents()).forEach(part -> collect(part.getGenericType(), types));
            }
        }
    }

    private List<String> runtimeNames(Class<?> type) throws Exception {
        List<String> names = new ArrayList<>();
        mapper.acceptJsonFormatVisitor(type, new JsonFormatVisitorWrapper.Base() {
            @Override
            public JsonObjectFormatVisitor expectObjectFormat(JavaType objectType) {
                return new JsonObjectFormatVisitor.Base(getContext()) {
                    @Override
                    public void property(BeanProperty property) {
                        names.add(property.getName());
                    }

                    @Override
                    public void optionalProperty(BeanProperty property) {
                        names.add(property.getName());
                    }
                };
            }
        });
        return names;
    }

    @SuppressWarnings("rawtypes")
    private static List<String> documentedNames(Class<?> type) {
        // springdoc 처럼 swagger-core 의 기본 변환기 앞에 앱의 변환기를 둔다.
        ModelConverters converters = new ModelConverters(true);
        converters.addConverter(new PydanticPgEnumModelConverter());
        converters.addConverter(new SwaggerJackson3Bridge());
        Schema schema = converters.resolveAsResolvedSchema(new AnnotatedType(type).resolveAsRef(false)).schema;
        return schema == null || schema.getProperties() == null ? List.of() : new ArrayList<String>(schema.getProperties().keySet());
    }
}
