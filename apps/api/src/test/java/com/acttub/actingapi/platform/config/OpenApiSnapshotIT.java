package com.acttub.actingapi.platform.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.file.Path;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.support.OpenApiSnapshot;

/**
 * springdoc 산출물을 커밋된 {@code spec/openapi.json} 에 고정한다.
 *
 * <p><b>이 JSON 이 곧 API 계약서이고, {@code apps/web} 이 여기서 타입을 생성한다</b>
 * ({@code pnpm --filter web generate:v2-schema}). 패키지를 옮기거나 DTO 를 건드릴 때 스키마
 * 이름·형상이 조용히 바뀌면 프론트의 생성 타입이 어긋난다.
 *
 * <p>🔁 <b>웹의 타입 생성원이 여기로 넘어왔다({@code SOMA-403} 5단계).</b> 그전까지 같은
 * 경로에 있던 것은 FastAPI 가 뽑은 스펙이었고, 계약 하네스가 Java 산출물을 그것에 semantic
 * diff 로 맞대고 있었다. 하네스는 4단계에서 사라졌고 파이썬 스펙은 5단계에서 사라진다 —
 * <b>넘기기 직전에 그 대조를 한 번 실측했다: 양쪽 스펙에서 생성한 웹 타입이 키 순서를
 * 맞추면 diff 0 이었다</b>(경로 32/32 · 컴포넌트 75/75 동일, docs/archive/soma287/M6-python-removal.md).
 *
 * <p>⚠ <b>이제 이 테스트가 보는 것은 "springdoc 산출물이 의도 없이 바뀌지 않았는가" 뿐이다.</b>
 * 대조 상대가 <b>커밋된 자기 스냅샷</b>이므로 {@code UPDATE_OPENAPI_SNAPSHOT=1} 로 다시 뜨면
 * 무엇을 바꿨든 초록이 된다. 스냅샷을 다시 뜰 때 diff 를 눈으로 보라는 아래 지시가 그래서
 * 형식이 아니다.
 *
 * <p><b>스펙이 의도적으로 바뀌었다면</b> {@code UPDATE_OPENAPI_SNAPSHOT=1 ./gradlew test
 * --tests '*OpenApiSnapshotIT*'}로 스냅샷을 다시 뜨고 <b>diff를 눈으로 확인한 뒤</b>
 * 웹 타입도 함께 재생성해 커밋한다. 갱신 모드는 일부러 실패로 끝난다 — 갱신한 채로 초록을
 * 받아 들고 가면 검사가 무력해진다.
 */
// 스위치로 여는 회원 경로도 문서에 싣는다. 운영에서 꺼 둔 것은 404 다.
@SpringBootTest(properties = {"JWT_SECRET=test-secret", "ACTTUB_READING_VOICE_COACHING_ENABLED=true"})
@AutoConfigureMockMvc
class OpenApiSnapshotIT {

    /** 테스트의 작업 디렉토리는 {@code apps/api} 다. 웹이 {@code ../api/spec/openapi.json} 으로 읽는 그 파일. */
    private static final Path SNAPSHOT = Path.of("spec/openapi.json");

    @Autowired
    MockMvc mvc;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping handlers;

    @Test
    void everyLocalReferenceResolvesForClientTypeGeneration() throws Exception {
        JsonNode document = new ObjectMapper().readTree(mvc.perform(get("/v3/api-docs"))
                .andReturn().getResponse().getContentAsString());
        assertReferences(document, document);
    }

    @Test
    void retiredPracticeRoutesAreNotPublishedByTheCurrentServer() throws Exception {
        JsonNode paths = new ObjectMapper().readTree(mvc.perform(get("/v3/api-docs"))
                .andReturn().getResponse().getContentAsString()).path("paths");
        for (String path : java.util.List.of("/v2/legacy-coach/start", "/v2/legacy-coach/reply", "/v2/legacy-coach/confirm",
                "/v2/reports/{practice_session_id}", "/v2/practice-sessions", "/v2/uploads/intents")) {
            assertThat(paths.has(path)).as("내린 연습 경로 %s", path).isFalse();
        }
        assertThat(paths.path("/v2/reports").has("get")).isFalse();
        // 같은 POST 주소는 챌린지 신고가 이어받는다. 옛 연습 리포트 작업을 노출하지 않는 것이 계약이다.
        assertThat(LenientJson.asText(paths.path("/v2/reports").path("post").path("operationId")))
                .isNotEqualTo("create_report_v2_reports_post");
    }

    private static void assertReferences(JsonNode document, JsonNode value) {
        if (value.isObject() && value.has("$ref")) {
            String ref = LenientJson.asText(value.path("$ref"));
            if (ref.startsWith("#/")) {
                assertThat(document.at(ref.substring(1)).isMissingNode())
                        .as("클라이언트 타입 생성에 필요한 참조 %s가 정의되어야 한다", ref).isFalse();
            }
        }
        value.forEach(child -> assertReferences(document, child));
    }

    /**
     * 문서에 없는 회원 경로를 막는다. 문서에 없으면 웹·앱이 응답 타입을 손으로 쓰게 된다. 아래는 앱이 JSON 으로
     * 부르지 않는 경로다 — 결제사·광고사 콜백, 브라우저로 여는 결제 창, 옛 앱에 404 만 답하는 지운 기능의 주소.
     */
    @Test
    void everyMemberRouteIsPublished() throws Exception {
        JsonNode paths = new ObjectMapper().readTree(mvc.perform(get("/v3/api-docs"))
                .andReturn().getResponse().getContentAsString()).path("paths");
        assertThat(handlers.getHandlerMethods().keySet().stream()
                .flatMap(mapping -> mapping.getPatternValues().stream())
                .filter(path -> path.startsWith("/v2/") && !paths.has(path)))
                .containsExactlyInAnyOrder("/v2/billing/store-notify/revenuecat", "/v2/coaching-rewards/ssv",
                        "/v2/billing/web/checkout/{state}", "/v2/billing/web/checkout/{state}/success",
                        "/v2/billing/web/checkout/{state}/fail", "/v2/entries/{id}/ai-report");
    }

    @Test
    void springdocOutputMatchesSnapshot() throws Exception {
        String body = mvc.perform(get("/v3/api-docs"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        OpenApiSnapshot.assertMatches(SNAPSHOT, new ObjectMapper().readTree(body));
    }
}
