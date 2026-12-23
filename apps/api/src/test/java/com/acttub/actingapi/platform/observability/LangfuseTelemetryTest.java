package com.acttub.actingapi.platform.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;

import com.acttub.actingapi.platform.http.RestClients;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * 보내는 모양을 못박는다.
 *
 * <p>OTLP 는 형태가 틀리면 <b>조용히 버려진다</b> — 서버가 200 을 주고 화면에는 아무것도
 * 안 뜬다. 그래서 여기서 잡지 못하면 운영에 올린 뒤에야 안 들어온다는 것을 알게 되고,
 * 그때는 무엇이 틀렸는지 볼 단서가 없다.
 */
@ExtendWith(OutputCaptureExtension.class)
class LangfuseTelemetryTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID PRACTICE = UUID.fromString("11112222-3333-4444-5555-666677778888");
    private static final UUID USER = UUID.fromString("99990000-1111-2222-3333-444455556666");
    private static final Instant STARTED = Instant.ofEpochSecond(1_700_000_000L, 123_456_789);

    /** 추적 ID 는 연습 세션 UUID 그대로다 — 이 값이 흩어진 호출을 한 기록으로 모은다. */
    @Test
    @DisplayName("추적 ID 는 연습 세션 UUID 의 16진수 32자다")
    void traceIdIsThePracticeSessionUuid() {
        assertThat(LangfuseTelemetry.traceId(PRACTICE))
                .isEqualTo("11112222333344445555666677778888")
                .hasSize(32);
    }

    @Test
    @DisplayName("Gemini 코치 호출의 토큰도 값이 계산되는 OpenAI 호출과 같은 usage_details 로 나간다")
    void geminiCoachTokensUseThePricedUsageKeys() throws Exception {
        LlmCall coach = new LlmCall(LlmStep.COACH_TURN, PRACTICE, USER, "gemini-3-flash-preview", "입력", "답",
                LlmTokens.of(190, 30, 220), STARTED, Duration.ofSeconds(2), null, Map.of());
        JsonNode span = telemetry(enabledEnvironment()).tracePayload(coach, null, null)
                .path("resourceSpans").path(0).path("scopeSpans").path(0).path("spans").path(0);
        Map<String, String> attributes = attributes(span);
        assertThat(attributes).containsEntry("langfuse.observation.model.name", "gemini-3-flash-preview");
        assertThat(MAPPER.readTree(attributes.get("langfuse.observation.usage_details")))
                .isEqualTo(MAPPER.readTree("{\"input\":190,\"output\":30,\"total\":220}"));
    }

    @Test
    @DisplayName("Gemini 캐시 적중 토큰은 input 합계를 바꾸지 않고 input_cached 칸으로 따로 나간다")
    void geminiCachedTokensGoToTheirOwnUsageKey() throws Exception {
        LlmCall coach = new LlmCall(LlmStep.COACH_TURN, PRACTICE, USER, "gemini-3-flash-preview", "입력", "답",
                LlmTokens.of(9000, 30, 9030, 7000), STARTED, Duration.ofSeconds(2), null, Map.of());
        JsonNode span = telemetry(enabledEnvironment()).tracePayload(coach, null, null)
                .path("resourceSpans").path(0).path("scopeSpans").path(0).path("spans").path(0);
        assertThat(MAPPER.readTree(attributes(span).get("langfuse.observation.usage_details")))
                .isEqualTo(MAPPER.readTree("{\"input\":9000,\"output\":30,\"total\":9030,\"input_cached\":7000}"));
    }

    @Test
    @DisplayName("호출 하나가 OTLP 한 건으로 조립된다")
    void callBecomesOneOtlpSpan() throws Exception {
        JsonNode payload = telemetry(Map.of(
                "LANGFUSE_HOST", "http://langfuse-web:3000",
                "LANGFUSE_PUBLIC_KEY", "pk",
                "LANGFUSE_SECRET_KEY", "sk"))
                .tracePayload(call(LlmStep.COACH_TURN, null), null, null);

        JsonNode span = payload.path("resourceSpans").path(0)
                .path("scopeSpans").path(0).path("spans").path(0);

        assertThat(LenientJson.asText(span.path("traceId"))).isEqualTo("11112222333344445555666677778888");
        assertThat(LenientJson.asText(span.path("spanId"))).hasSize(16);
        assertThat(LenientJson.asText(span.path("name"))).isEqualTo("coach.turn");
        // 나노초 시각은 64비트라 문자열이어야 한다 — 숫자로 실으면 큰 값이 깨진다.
        assertThat(span.path("startTimeUnixNano").isString()).isTrue();
        assertThat(LenientJson.asText(span.path("startTimeUnixNano"))).isEqualTo("1700000000123456789");
        assertThat(LenientJson.asText(span.path("endTimeUnixNano"))).isEqualTo("1700000002123456789");
        assertThat(LenientJson.asInt(span.path("status").path("code"))).isEqualTo(1);

        Map<String, String> attributes = attributes(span);
        assertThat(attributes)
                .containsEntry("langfuse.session.id", PRACTICE.toString())
                .containsEntry("langfuse.user.id", USER.toString())
                .containsEntry("langfuse.observation.type", "generation")
                .containsEntry("langfuse.observation.model.name", "gpt-5.6-luna")
                .containsEntry("gen_ai.request.model", "gpt-5.6-luna")
                .containsEntry("langfuse.observation.input", "시스템\n입력")
                .containsEntry("langfuse.observation.output", "모델이 낸 말")
                .containsEntry("langfuse.observation.metadata.step", "COACH_TURN")
                .containsEntry("langfuse.observation.metadata.turn", "3");
        assertThat(MAPPER.readTree(attributes.get("langfuse.observation.usage_details")))
                .isEqualTo(MAPPER.readTree("{\"input\":11,\"output\":22,\"total\":33}"));
    }

    /** 실패한 호출도 같은 모양으로 남는다 — 실패만 사라지면 비율을 셀 수 없다. */
    @Test
    @DisplayName("실패한 호출은 ERROR 상태로 남는다")
    void failedCallCarriesErrorStatus() {
        JsonNode span = telemetry(enabledEnvironment())
                .tracePayload(call(LlmStep.OBSERVATION, "타임아웃"), null, null)
                .path("resourceSpans").path(0).path("scopeSpans").path(0).path("spans").path(0);

        assertThat(LenientJson.asInt(span.path("status").path("code"))).isEqualTo(2);
        assertThat(LenientJson.asText(span.path("status").path("message"))).isEqualTo("타임아웃");
        assertThat(attributes(span)).containsEntry("langfuse.observation.level", "ERROR");
    }

    @Test
    @DisplayName("제공자가 알려 준 비용은 cost_details 의 total 로 나가고, 모르면 속성이 없다")
    void providerCostGoesToCostDetails() throws Exception {
        LlmCall call = new LlmCall(
                LlmStep.SCRIPT_REVIEW, PRACTICE, null, "typesafe/jev-1.14-20261014",
                "질문", "", LlmTokens.of(373, 31, 404), STARTED, Duration.ofMillis(10), null, Map.of());

        Map<String, String> priced = attributes(telemetry(enabledEnvironment()).tracePayload(call.withCost(0.000015666), null, null)
                .path("resourceSpans").path(0).path("scopeSpans").path(0).path("spans").path(0));
        Map<String, String> unpriced = attributes(telemetry(enabledEnvironment()).tracePayload(call, null, null)
                .path("resourceSpans").path(0).path("scopeSpans").path(0).path("spans").path(0));

        assertThat(LenientJson.asDouble(MAPPER.readTree(priced.get("langfuse.observation.cost_details")).path("total"))).isEqualTo(0.000015666);
        assertThat(unpriced).doesNotContainKey("langfuse.observation.cost_details");
    }

    /** 값이 없는 칸은 속성을 만들지 않는다 — 빈 속성은 화면에서 빈 줄로 남는다. */
    @Test
    @DisplayName("토큰을 모르면 사용량 속성을 만들지 않는다")
    void unknownTokensProduceNoUsageAttribute() {
        LlmCall call = new LlmCall(
                LlmStep.TRANSCRIPTION, PRACTICE, null, "gemini-3.5-transcribe",
                "입력", "출력", LlmTokens.unknown(), STARTED, Duration.ofMillis(10), null, Map.of());

        Map<String, String> attributes = attributes(telemetry(enabledEnvironment())
                .tracePayload(call, null, null)
                .path("resourceSpans").path(0).path("scopeSpans").path(0).path("spans").path(0));

        assertThat(attributes).doesNotContainKey("langfuse.observation.usage_details");
        assertThat(attributes).doesNotContainKey("langfuse.user.id");
    }

    @Test
    @DisplayName("점수는 같은 추적 ID 에 붙는다")
    void scoreAttachesToTheSameTrace() {
        LangfuseTelemetry telemetry = telemetry(enabledEnvironment());

        JsonNode flag = telemetry.scorePayload(
                LlmScore.flag(PRACTICE, "coach.fallback_used", true));
        assertThat(LenientJson.asText(flag.path("traceId"))).isEqualTo("11112222333344445555666677778888");
        assertThat(LenientJson.asText(flag.path("name"))).isEqualTo("coach.fallback_used");
        assertThat(LenientJson.asText(flag.path("dataType"))).isEqualTo("BOOLEAN");
        assertThat(LenientJson.asDouble(flag.path("value"))).isEqualTo(1.0);

        JsonNode category = telemetry.scorePayload(
                LlmScore.category(PRACTICE, "coach.validation_failure", "forbidden_language"));
        assertThat(LenientJson.asText(category.path("dataType"))).isEqualTo("CATEGORICAL");
        assertThat(LenientJson.asText(category.path("value"))).isEqualTo("forbidden_language");

        JsonNode number = telemetry.scorePayload(LlmScore.number(PRACTICE, "observation.count", 7));
        assertThat(LenientJson.asText(number.path("dataType"))).isEqualTo("NUMERIC");
        assertThat(LenientJson.asDouble(number.path("value"))).isEqualTo(7.0);
    }

    /** 설정이 비면 통째로 꺼진다 — 로컬·시험에서 관측 없이 도는 것이 정상이다. */
    @Test
    @DisplayName("설정이 비면 아무것도 보내지 않는다")
    void missingConfigurationDisablesEverything() {
        List<Runnable> submitted = new ArrayList<>();
        LangfuseTelemetry telemetry = new LangfuseTelemetry(MAPPER, Map.<String, String>of()::get, submitted::add);

        telemetry.record(call(LlmStep.REPORT, null));
        telemetry.score(LlmScore.flag(PRACTICE, "coach.regenerated", true));

        assertThat(telemetry.isEnabled()).isFalse();
        assertThat(submitted).isEmpty();
    }

    /** 키만 빠져도 꺼진다 — 반쯤 켜진 채로 인증 실패를 반복하지 않는다. */
    @Test
    @DisplayName("주소만 있고 키가 없으면 꺼진다")
    void hostWithoutKeysIsDisabled() {
        assertThat(telemetry(Map.of("LANGFUSE_HOST", "http://langfuse-web:3000")).isEnabled())
                .isFalse();
    }

    /** 큐가 차면 버린다. 관측을 잃는 것이 배우를 기다리게 하는 것보다 낫다. */
    @Test
    @DisplayName("보내는 쪽이 거절하면 삼키고 버린 수를 센다")
    void rejectedSendsAreDroppedNotThrown() {
        Executor rejecting = runnable -> {
            throw new java.util.concurrent.RejectedExecutionException("큐가 찼다");
        };
        LangfuseTelemetry telemetry =
                new LangfuseTelemetry(MAPPER, enabledEnvironment()::get, rejecting);

        telemetry.record(call(LlmStep.MEMORY_EXTRACTION, null));
        telemetry.score(LlmScore.number(PRACTICE, "observation.chars", 1200));

        assertThat(telemetry.droppedCount()).isEqualTo(2);
    }

    /**
     * 홈서버 Langfuse 는 평문 주소였다. HTTP/2 업그레이드를 시도하면 서버가 응답 없이
     * 끊어 기록이 전부 버려졌다(dev 실측, 2026-09-13) — 전송 코드는 멀쩡히 돌면서.
     */
    @Test
    @DisplayName("관측 전송은 HTTP/1.1 로 고정한다")
    void sendsOverHttp11() {
        assertThat(LangfuseTelemetry.httpClient().version())
                .isEqualTo(java.net.http.HttpClient.Version.HTTP_1_1);
    }

    @Test
    @DisplayName("HTTP 요청은 v4 헤더와 Basic 인증을 싣고 전송은 일꾼이 맡는다")
    void sendsV4TraceAndScoresOnlyWhenTheWorkerRuns() {
        var builder = RestClients.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        List<Runnable> submitted = new ArrayList<>();
        var telemetry = new LangfuseTelemetry(MAPPER, enabledEnvironment()::get,
                submitted::add, builder::build);
        server.expect(requestTo("http://langfuse-web:3000/api/public/otel/v1/traces"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Basic cGs6c2s="))
                .andExpect(header("x-langfuse-ingestion-version", "4"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.resourceSpans[0].scopeSpans[0].spans[0].traceId")
                        .value("11112222333344445555666677778888"))
                .andExpect(jsonPath("$.resourceSpans[0].scopeSpans[0].spans[0].name").value("coach.turn"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://langfuse-web:3000/api/public/scores"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Basic cGs6c2s="))
                .andExpect(headerDoesNotExist("x-langfuse-ingestion-version"))
                .andExpect(content().json("""
                        {"traceId":"11112222333344445555666677778888",
                         "name":"coach.regenerated","dataType":"BOOLEAN","value":1.0}
                        """))
                .andRespond(withSuccess());

        telemetry.record(call(LlmStep.COACH_TURN, null));
        telemetry.score(LlmScore.flag(PRACTICE, "coach.regenerated", true));

        assertThat(submitted).hasSize(2);
        submitted.forEach(Runnable::run);
        server.verify();
    }

    @Test
    @DisplayName("HTTP 오류와 연결 실패는 삼키고 응답 본문과 예외 메시지를 로그에 싣지 않는다")
    void transportFailuresNeverExposeResponseOrExceptionText(CapturedOutput output) {
        var builder = RestClients.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var telemetry = new LangfuseTelemetry(MAPPER, enabledEnvironment()::get,
                Runnable::run, builder::build);
        server.expect(requestTo("http://langfuse-web:3000/api/public/otel/v1/traces"))
                .andRespond(withServerError().body("응답에 섞인 민감값 표식"));
        server.expect(requestTo("http://langfuse-web:3000/api/public/scores"))
                .andRespond(withException(new IOException("예외에 섞인 민감값 표식")));

        assertThatCode(() -> telemetry.record(call(LlmStep.COACH_TURN, null))).doesNotThrowAnyException();
        assertThatCode(() -> telemetry.score(LlmScore.number(PRACTICE, "observation.count", 1)))
                .doesNotThrowAnyException();

        server.verify();
        assertThat(output.getAll()).contains("LLM 관측 전송 실패")
                .doesNotContain("응답에 섞인 민감값 표식", "예외에 섞인 민감값 표식", "Basic cGs6c2s=");
    }

    @Test
    @DisplayName("비동기 조립 실패를 삼킨 뒤에도 다음 관측을 처리한다")
    void serializationFailureCannotEscapeTheWorker() {
        List<Runnable> submitted = new ArrayList<>();
        var builder = RestClients.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var telemetry = new LangfuseTelemetry(MAPPER, enabledEnvironment()::get, submitted::add, builder::build);
        server.expect(requestTo("http://langfuse-web:3000/api/public/scores")).andRespond(withSuccess());
        telemetry.record(new LlmCall(LlmStep.REPORT, PRACTICE, USER, "model", "입력", "출력",
                null, STARTED, Duration.ofSeconds(Long.MAX_VALUE), null, Map.of()));
        telemetry.score(LlmScore.number(PRACTICE, "observation.count", 1));

        assertThat(submitted).hasSize(2);
        assertThatCode(() -> submitted.forEach(Runnable::run)).doesNotThrowAnyException();
        server.verify();
    }

    @Test
    @DisplayName("설정 중 하나라도 비면 HTTP 클라이언트도 만들지 않는다")
    void partialConfigurationDoesNotCreateAClientOrSubmitWork() {
        for (String key : enabledEnvironment().keySet()) {
            var environment = new java.util.HashMap<>(enabledEnvironment());
            environment.put(key, " \t ");
            var telemetry = new LangfuseTelemetry(MAPPER, environment::get,
                    task -> { throw new AssertionError("꺼진 관측은 일을 맡기지 않는다"); },
                    () -> { throw new AssertionError("꺼진 관측은 클라이언트를 만들지 않는다"); });
            telemetry.record(call(LlmStep.REPORT, null));
            telemetry.score(LlmScore.flag(PRACTICE, "coach.regenerated", false));
            assertThat(telemetry.isEnabled()).isFalse();
        }
    }

    @Test
    @DisplayName("연습 세션이 없으면 호출과 점수를 조립하거나 전송하지 않는다")
    void nullPracticeDoesNotSubmitCallsOrScores() {
        var telemetry = new LangfuseTelemetry(MAPPER, enabledEnvironment()::get,
                task -> { throw new AssertionError("연습을 모르면 일을 맡기지 않는다"); });
        telemetry.record(new LlmCall(LlmStep.REPORT, null, USER, "model", "입력", "출력",
                null, STARTED, Duration.ZERO, null, Map.of()));
        telemetry.score(LlmScore.flag(null, "coach.regenerated", false));
    }

    @Test
    @DisplayName("실행 환경을 정하면 기록 전체에 그 이름이 붙는다")
    void tracingEnvironmentIsAttachedToTheResource() {
        JsonNode resource = resource(telemetry(environmentWith("production"))
                .tracePayload(call(LlmStep.COACH_TURN, null), null, null));

        assertThat(attributes(resource))
                .containsEntry("service.name", "acttub-api")
                .containsEntry("langfuse.environment", "production");
    }

    @Test
    @DisplayName("실행 환경을 안 정하면 환경 속성을 만들지 않는다")
    void missingTracingEnvironmentLeavesTheResourceAlone() {
        JsonNode resource = resource(telemetry(enabledEnvironment())
                .tracePayload(call(LlmStep.COACH_TURN, null), null, null));

        assertThat(attributes(resource)).containsOnlyKeys("service.name");
    }

    /**
     * 규칙에 안 맞는 이름을 그대로 실으면 수집 자체가 거절당해 기록이 통째로 사라진다.
     * 환경 구분을 잃는 것보다 낫지 않으므로, 틀린 값은 버리고 기본 환경으로 보낸다.
     */
    @Test
    @DisplayName("규칙에 안 맞는 환경 이름은 버리고 기록은 그대로 보낸다")
    void invalidTracingEnvironmentIsDroppedWithoutBreakingTheTrace() {
        List<String> invalid = List.of(
                "Production",      // 대문자
                "prod env",        // 공백
                "prod!",           // 기호
                "langfuse-prod",   // langfuse 로 시작
                "a".repeat(41));   // 40자 초과

        for (String value : invalid) {
            JsonNode payload = telemetry(environmentWith(value))
                    .tracePayload(call(LlmStep.COACH_TURN, null), null, null);

            assertThat(attributes(resource(payload))).as(value).containsOnlyKeys("service.name");
            assertThat(LenientJson.asText(payload.path("resourceSpans").path(0).path("scopeSpans").path(0)
                    .path("spans").path(0).path("traceId"))).as(value)
                    .isEqualTo("11112222333344445555666677778888");
        }
    }

    // --- 프롬프트 버전 연결 (SOMA-585) -----------------------------------------

    private static final String PROMPTS = "http://langfuse-web:3000/api/public/v2/prompts";
    private static final String TRACES = "http://langfuse-web:3000/api/public/otel/v1/traces";
    private static final LlmPrompt LOOP = new LlmPrompt("coach.practice-loop", "템플릿 본문");

    @Test
    @DisplayName("프롬프트를 실으면 기록에 이름과 버전이 붙는다")
    void promptVersionIsAttachedToTheObservation() {
        JsonNode span = span(telemetry(enabledEnvironment())
                .tracePayload(call(LlmStep.COACH_TURN, null).withPrompt(LOOP), 4, null));

        assertThat(attributes(span))
                .containsEntry("langfuse.observation.prompt.name", "coach.practice-loop")
                .containsEntry("langfuse.observation.metadata.prompt", "coach.practice-loop");
        // 버전은 정수다 — OTLP/JSON 에서 64비트 정수는 문자열로 싣는다.
        assertThat(intAttribute(span, "langfuse.observation.prompt.version")).isEqualTo("4");
    }

    @Test
    @DisplayName("버전을 모르면 이름만 metadata 로 남기고 연결 속성은 만들지 않는다")
    void unknownVersionLeavesOnlyTheName() {
        JsonNode span = span(telemetry(enabledEnvironment())
                .tracePayload(call(LlmStep.COACH_TURN, null).withPrompt(LOOP), null, null));

        assertThat(attributes(span))
                .containsEntry("langfuse.observation.metadata.prompt", "coach.practice-loop")
                .doesNotContainKeys("langfuse.observation.prompt.name", "langfuse.observation.prompt.version");
    }

    @Test
    @DisplayName("같은 환경의 현재 버전이 같은 내용이면 새로 만들지 않고 그 번호를 쓴다")
    void sameContentReusesTheEnvironmentVersion() {
        var builder = RestClients.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var telemetry = new LangfuseTelemetry(MAPPER, environmentWith("production")::get, Runnable::run, builder::build);
        server.expect(requestTo(PROMPTS + "/coach.practice-loop?label=production"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Basic cGs6c2s="))
                .andRespond(withSuccess("""
                        {"name":"coach.practice-loop","version":4,"type":"text","prompt":"템플릿 본문"}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(TRACES))
                .andExpect(content().string(containsString("\"intValue\":\"4\"")))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        telemetry.record(call(LlmStep.COACH_TURN, null).withPrompt(LOOP));

        server.verify();
    }

    @Test
    @DisplayName("같은 환경에 없으면 그 환경 라벨로 새 버전을 등록하고 받은 번호를 쓴다")
    void missingPromptIsRegisteredWithTheEnvironmentLabel() {
        var builder = RestClients.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var telemetry = new LangfuseTelemetry(MAPPER, environmentWith("production")::get, Runnable::run, builder::build);
        server.expect(requestTo(PROMPTS + "/coach.practice-loop?label=production"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(PROMPTS))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Basic cGs6c2s="))
                .andExpect(content().json("""
                        {"name":"coach.practice-loop","type":"text","prompt":"템플릿 본문","labels":["production"]}
                        """))
                .andRespond(withSuccess("""
                        {"name":"coach.practice-loop","version":1,"type":"text","prompt":"템플릿 본문"}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(TRACES))
                .andExpect(content().string(containsString("\"intValue\":\"1\"")))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        telemetry.record(call(LlmStep.COACH_TURN, null).withPrompt(LOOP));

        server.verify();
    }

    @Test
    @DisplayName("같은 환경의 현재 버전과 내용이 다르면 새 버전을 등록한다")
    void changedContentBecomesANewVersion() {
        var builder = RestClients.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var telemetry = new LangfuseTelemetry(MAPPER, environmentWith("development")::get, Runnable::run, builder::build);
        server.expect(requestTo(PROMPTS + "/coach.practice-loop?label=development"))
                .andRespond(withSuccess("""
                        {"name":"coach.practice-loop","version":7,"type":"text","prompt":"예전 본문"}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(PROMPTS)).andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"labels\":[\"development\"]}"))
                .andRespond(withSuccess("{\"version\":8}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(TRACES))
                .andExpect(content().string(containsString("\"intValue\":\"8\"")))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        telemetry.record(call(LlmStep.COACH_TURN, null).withPrompt(LOOP));

        server.verify();
    }

    @Test
    @DisplayName("한 번 알아낸 버전은 다시 묻지 않는다")
    void resolvedVersionIsCached() {
        var builder = RestClients.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var telemetry = new LangfuseTelemetry(MAPPER, environmentWith("production")::get, Runnable::run, builder::build);
        server.expect(requestTo(PROMPTS + "/coach.practice-loop?label=production"))
                .andRespond(withSuccess("{\"version\":4,\"prompt\":\"템플릿 본문\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(TRACES)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(TRACES))
                .andExpect(content().string(containsString("\"intValue\":\"4\"")))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        telemetry.record(call(LlmStep.COACH_TURN, null).withPrompt(LOOP));
        telemetry.record(call(LlmStep.COACH_TURN, null).withPrompt(LOOP));

        server.verify();
    }

    /** 프롬프트 저장소가 죽어도 기록은 나가야 한다. 실패를 기억하면 살아난 뒤에도 영영 연결되지 않는다. */
    @Test
    @DisplayName("프롬프트 조회가 실패해도 기록은 보내고, 실패는 기억하지 않아 다음에 다시 묻는다")
    void promptFailureStillSendsTheTraceAndIsRetried(CapturedOutput output) {
        var builder = RestClients.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var telemetry = new LangfuseTelemetry(MAPPER, environmentWith("production")::get, Runnable::run, builder::build);
        server.expect(requestTo(PROMPTS + "/coach.practice-loop?label=production"))
                .andRespond(withServerError().body("응답에 섞인 민감값 표식"));
        server.expect(requestTo(TRACES))
                .andExpect(content().string(not(containsString("langfuse.observation.prompt.version"))))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(PROMPTS + "/coach.practice-loop?label=production"))
                .andRespond(withSuccess("{\"version\":4,\"prompt\":\"템플릿 본문\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(TRACES))
                .andExpect(content().string(containsString("\"intValue\":\"4\"")))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        assertThatCode(() -> telemetry.record(call(LlmStep.COACH_TURN, null).withPrompt(LOOP)))
                .doesNotThrowAnyException();
        telemetry.record(call(LlmStep.COACH_TURN, null).withPrompt(LOOP));

        server.verify();
        assertThat(output.getAll()).contains("프롬프트 버전 확인 실패").doesNotContain("응답에 섞인 민감값 표식");
    }

    @Test
    @DisplayName("환경을 안 정하면 default 라벨을 쓰고, 이름의 특수문자는 경로에서 인코딩한다")
    void missingEnvironmentUsesDefaultLabelAndEncodesTheName() {
        var builder = RestClients.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var telemetry = new LangfuseTelemetry(MAPPER, enabledEnvironment()::get, Runnable::run, builder::build);
        server.expect(requestTo(PROMPTS + "/coach.direct.correction%2Bunsure?label=default"))
                .andRespond(withSuccess("{\"version\":2,\"prompt\":\"조립본\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(TRACES)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        telemetry.record(call(LlmStep.COACH_TURN, null)
                .withPrompt(new LlmPrompt("coach.direct.correction+unsure", "조립본")));

        server.verify();
    }

    @Test
    @DisplayName("프롬프트는 이름과 본문이 있어야 만든다")
    void promptRequiresNameAndText() {
        assertThatThrownBy(() -> new LlmPrompt(" ", "본문")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LlmPrompt("coach.x", null)).isInstanceOf(NullPointerException.class);
    }

    private static JsonNode span(JsonNode payload) {
        return payload.path("resourceSpans").path(0).path("scopeSpans").path(0).path("spans").path(0);
    }

    private static String intAttribute(JsonNode span, String key) {
        for (JsonNode entry : span.path("attributes")) {
            if (key.equals(LenientJson.asText(entry.path("key")))) {
                return LenientJson.asText(entry.path("value").path("intValue"), null);
            }
        }
        return null;
    }

    private static LangfuseTelemetry telemetry(Map<String, String> environment) {
        return new LangfuseTelemetry(MAPPER, environment::get, Runnable::run);
    }

    private static Map<String, String> enabledEnvironment() {
        return Map.of(
                "LANGFUSE_HOST", "http://langfuse-web:3000",
                "LANGFUSE_PUBLIC_KEY", "pk",
                "LANGFUSE_SECRET_KEY", "sk");
    }

    private static LlmCall call(LlmStep step, String errorMessage) {
        return new LlmCall(
                step,
                PRACTICE,
                USER,
                "gpt-5.6-luna",
                "시스템\n입력",
                "모델이 낸 말",
                LlmTokens.of(11, 22, 33),
                STARTED,
                Duration.ofSeconds(2),
                errorMessage,
                LlmCall.metadata("turn", "3", "blockage", null));
    }

    private static Map<String, String> environmentWith(String tracingEnvironment) {
        Map<String, String> values = new java.util.LinkedHashMap<>(enabledEnvironment());
        values.put("LANGFUSE_TRACING_ENVIRONMENT", tracingEnvironment);
        return values;
    }

    private static JsonNode resource(JsonNode payload) {
        return payload.path("resourceSpans").path(0).path("resource");
    }

    private static Map<String, String> attributes(JsonNode span) {
        Map<String, String> values = new java.util.LinkedHashMap<>();
        span.path("attributes").forEach(entry ->
                values.put(LenientJson.asText(entry.path("key")),
                        LenientJson.asText(entry.path("value").path("stringValue"))));
        return values;
    }
}
