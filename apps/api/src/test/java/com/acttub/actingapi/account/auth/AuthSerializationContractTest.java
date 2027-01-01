package com.acttub.actingapi.account.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.support.WireJson;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class AuthSerializationContractTest {
    @Test
    void onlyThreeM2RequestsExplicitlyAllowUnknownKeys() throws Exception {
        for (Class<?> type : List.of(AuthDtos.LoginRequest.class, AuthDtos.LogoutRequest.class, AuthDtos.RefreshRequest.class)) {
            assertThat(type.getAnnotation(JsonIgnoreProperties.class).ignoreUnknown()).isTrue();
        }
        var request = WireJson.MAPPER.readValue("""
                {"provider":"development","id_token":"u","future":1}
                """, AuthDtos.LoginRequest.class);
        assertThat(request.idToken()).isEqualTo("u");
    }

    /**
     * 위 테스트가 어노테이션을, 이 테스트가 <b>커밋된 스펙</b>을 본다. 둘이 갈리면 웹이 받는
     * 계약서와 서버가 실제로 받아주는 것이 어긋난다. 대조 상대는 {@code SOMA-403} 5단계까지
     * 파이썬 스펙이었고, 지금은 springdoc 이 뜬 {@code spec/openapi.json} 이다.
     */
    @Test
    void committedOpenApiDerivesTheSameAuthAllowSet() throws Exception {
        JsonNode root = WireJson.MAPPER.readTree(Path.of("spec/openapi.json").toFile());
        Set<String> allowed = new TreeSet<>();
        root.path("paths").properties().stream()
                .filter(path -> path.getKey().startsWith("/v2/auth/"))
                .forEach(path -> path.getValue().properties().forEach(op -> {
                    JsonNode schema = op.getValue().at("/requestBody/content/application~1json/schema/$ref");
                    if (schema.isString()) {
                        String ref = LenientJson.asText(schema);
                        String name = ref.substring(ref.lastIndexOf('/') + 1);
                        if (!root.at("/components/schemas/" + name).path("additionalProperties").isBoolean()) {
                            allowed.add(name);
                        }
                    }
                }));
        assertThat(allowed).containsExactly("LoginRequest", "LogoutRequest", "RefreshRequest");
    }
}
