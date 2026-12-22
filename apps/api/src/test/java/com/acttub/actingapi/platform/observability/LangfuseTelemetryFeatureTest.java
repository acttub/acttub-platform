package com.acttub.actingapi.platform.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.platform.http.RestClients;
import com.acttub.actingapi.platform.json.LenientJson;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.MockRestServiceServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * 기능 이름·Pro 여부를 달고, 처리방침이 원문 기록을 적지 않은 기능은 계량만 보낸다(SOMA-1331).
 */
class LangfuseTelemetryFeatureTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID PRACTICE = UUID.fromString("11112222-3333-4444-5555-666677778888");
    private static final UUID USER = UUID.fromString("99990000-1111-2222-3333-444455556666");
    private static final Instant STARTED = Instant.parse("2026-12-18T03:00:00Z");
    private static final Map<String, String> ENABLED = Map.of(
            "LANGFUSE_HOST", "http://langfuse-web:3000",
            "LANGFUSE_PUBLIC_KEY", "pk",
            "LANGFUSE_SECRET_KEY", "sk");

    @Test
    @DisplayName("호출마다 기능 이름(스펙 id)을 달고, 기록 이름은 그 기능의 영역이다")
    void everyCallCarriesItsFeatureAndTheTraceIsNamedAfterTheArea() {
        Map<String, String> coach = attributes(payload(call(LlmStep.COACH_TURN, PRACTICE), null));
        Map<String, String> split = attributes(payload(call(LlmStep.SCRIPT_SPLIT, PRACTICE), null));

        assertThat(coach).containsEntry("langfuse.observation.metadata.feature", "practice.coach")
                .containsEntry("langfuse.trace.name", "practice");
        assertThat(split).containsEntry("langfuse.observation.metadata.feature", "reading.script")
                .containsEntry("langfuse.trace.name", "reading");
    }

    @Test
    @DisplayName("일지는 노트와 다른 단계·기능으로 남는다")
    void journalIsItsOwnStep() {
        assertThat(LlmStep.JOURNAL.feature()).isEqualTo(LlmFeature.PRACTICE_JOURNAL);
        assertThat(LlmStep.REPORT.feature()).isEqualTo(LlmFeature.PRACTICE_NOTE);
        assertThat(LlmStep.JOURNAL.spanName()).isNotEqualTo(LlmStep.REPORT.spanName());
    }

    @Test
    @DisplayName("Pro 여부를 알면 true·false 로 달고, 모르면 달지 않는다")
    void proIsTaggedOnlyWhenKnown() {
        assertThat(attributes(payload(call(LlmStep.COACH_TURN, PRACTICE), true)))
                .containsEntry("langfuse.observation.metadata.pro", "true");
        assertThat(attributes(payload(call(LlmStep.COACH_TURN, PRACTICE), false)))
                .containsEntry("langfuse.observation.metadata.pro", "false");
        assertThat(attributes(payload(call(LlmStep.COACH_TURN, PRACTICE), null)))
                .doesNotContainKey("langfuse.observation.metadata.pro");
    }

    @Test
    @DisplayName("원문 기록을 고지하지 않은 기능은 입력·출력·회원·세션 없이 계량만 보낸다")
    void meteredFeaturesSendNoContentNorIdentity() {
        LlmCall voice = new LlmCall(LlmStep.VOICE, PRACTICE, USER, "fish-audio/s3-pro", "상대 대사 원문", "답",
                LlmTokens.ofText("안녕 hi"), STARTED, Duration.ofMillis(800), null, LlmCall.metadata("stage", "openrouter_paid"));

        JsonNode span = span(payload(voice, true));
        Map<String, String> attributes = attributes(span);

        assertThat(LlmFeature.READING_CLOUD_VOICE.recordsContent()).isFalse();
        assertThat(attributes).doesNotContainKeys("langfuse.observation.input", "langfuse.observation.output",
                "langfuse.user.id", "langfuse.session.id");
        assertThat(attributes).containsEntry("langfuse.observation.model.name", "fish-audio/s3-pro")
                .containsEntry("langfuse.observation.metadata.feature", "reading.cloud-voice")
                .containsEntry("langfuse.observation.metadata.pro", "true")
                .containsEntry("langfuse.observation.metadata.stage", "openrouter_paid")
                .containsEntry("langfuse.trace.name", "reading");
        assertThat(LenientJson.asText(span.path("traceId"))).isNotEqualTo(LangfuseTelemetry.traceId(PRACTICE))
                .doesNotContain(USER.toString().replace("-", ""));
    }

    @Test
    @DisplayName("계량 기록은 기능·날짜(UTC)마다 한 기록에 모인다")
    void meteredCallsShareOneTracePerFeatureAndDay() {
        String morning = traceId(meteredAt(LlmStep.VOICE, STARTED));
        String evening = traceId(meteredAt(LlmStep.VOICE, STARTED.plus(Duration.ofHours(10))));
        String nextDay = traceId(meteredAt(LlmStep.VOICE, STARTED.plus(Duration.ofDays(1))));
        String otherFeature = traceId(meteredAt(LlmStep.SCRIPT_COCREATE, STARTED));

        assertThat(morning).hasSize(32).isEqualTo(evening).isNotEqualTo(nextDay).isNotEqualTo(otherFeature);
    }

    @Test
    @DisplayName("dev·운영이 한 프로젝트라 계량 기록은 환경마다 따로 모인다")
    void meteredTracesAreSplitByEnvironment() {
        Map<String, String> dev = new LinkedHashMap<>(ENABLED);
        dev.put("LANGFUSE_TRACING_ENVIRONMENT", "dev");
        Map<String, String> production = new LinkedHashMap<>(ENABLED);
        production.put("LANGFUSE_TRACING_ENVIRONMENT", "production");
        LlmCall call = meteredAt(LlmStep.VOICE, STARTED);

        String devTrace = LenientJson.asText(span(new LangfuseTelemetry(MAPPER, dev::get, Runnable::run)
                .tracePayload(call, null, null)).path("traceId"));
        String productionTrace = LenientJson.asText(span(new LangfuseTelemetry(MAPPER, production::get, Runnable::run)
                .tracePayload(call, null, null)).path("traceId"));

        assertThat(devTrace).isNotEqualTo(productionTrace);
    }

    @Test
    @DisplayName("목소리 합성의 사용량은 입력 글자 수와 UTF-8 바이트 수로 나간다")
    void voiceUsageIsCharactersAndBytes() throws Exception {
        LlmTokens used = LlmTokens.ofText("안녕 hi");

        assertThat(used.inputCharacters()).isEqualTo(5);
        assertThat(used.inputUtf8Bytes()).isEqualTo(9);
        assertThat(MAPPER.readTree(attributes(payload(meteredAt(LlmStep.VOICE, STARTED), null))
                .get("langfuse.observation.usage_details")))
                .isEqualTo(MAPPER.readTree("{\"input_characters\":5,\"input_utf8_bytes\":9}"));
    }

    @Test
    @DisplayName("계량 기록은 묶는 열쇠 없이도 보내고, 원문 기록은 열쇠가 없으면 보내지 않는다")
    void meteredCallsDoNotNeedAKey() {
        List<Runnable> submitted = new ArrayList<>();
        LangfuseTelemetry telemetry = new LangfuseTelemetry(MAPPER, ENABLED::get, submitted::add);

        telemetry.record(call(LlmStep.VOICE, null));
        telemetry.record(call(LlmStep.COACH_TURN, null));

        assertThat(submitted).hasSize(1);
    }

    @Test
    @DisplayName("Pro 여부는 보내는 일꾼에서 회원 id 로 묻고, 묻다 실패해도 기록은 나간다")
    void proIsLookedUpOnTheSenderAndAFailedLookupStillSends() {
        List<UUID> asked = new ArrayList<>();
        List<Runnable> submitted = new ArrayList<>();
        var builder = RestClients.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://langfuse-web:3000/api/public/otel/v1/traces"))
                .andExpect(request -> assertThat(request.getBody().toString())
                        .contains("\"langfuse.observation.metadata.pro\"").contains("\"stringValue\":\"true\""))
                .andRespond(withSuccess());
        server.expect(requestTo("http://langfuse-web:3000/api/public/otel/v1/traces"))
                .andExpect(request -> assertThat(request.getBody().toString())
                        .doesNotContain("langfuse.observation.metadata.pro"))
                .andRespond(withSuccess());
        LangfuseTelemetry telemetry = new LangfuseTelemetry(MAPPER, ENABLED::get, submitted::add, builder::build,
                userId -> {
                    asked.add(userId);
                    if (asked.size() > 1) throw new IllegalStateException("db down");
                    return true;
                });

        telemetry.record(call(LlmStep.COACH_TURN, PRACTICE));
        telemetry.record(call(LlmStep.COACH_TURN, PRACTICE));
        assertThat(asked).as("부르는 쪽 스레드에서는 묻지 않는다").isEmpty();

        assertThatCode(() -> submitted.forEach(Runnable::run)).doesNotThrowAnyException();
        assertThat(asked).containsExactly(USER, USER);
        server.verify();
    }

    @Test
    @DisplayName("기능 이름은 모두 docs/specs 기능 표에 있는 스펙 id 다")
    void everyFeatureIsASpecId() throws Exception {
        String table = Files.readString(Path.of("../../docs/specs/README.md"), StandardCharsets.UTF_8);

        assertThat(Arrays.stream(LlmFeature.values()).map(LlmFeature::id))
                .allSatisfy(id -> assertThat(table).as("스펙 id " + id).contains("[" + id + " "));
    }

    private static LlmCall call(LlmStep step, UUID practice) {
        return new LlmCall(step, practice, USER, "gemini-3-flash-preview", "입력", "출력",
                LlmTokens.of(1, 2, 3), STARTED, Duration.ofSeconds(1), null, Map.of());
    }

    private static LlmCall meteredAt(LlmStep step, Instant startedAt) {
        return new LlmCall(step, null, USER, "fish-audio/s3-pro", "", "", LlmTokens.ofText("안녕 hi"),
                startedAt, Duration.ofMillis(10), null, Map.of());
    }

    private static JsonNode payload(LlmCall call, Boolean pro) {
        return new LangfuseTelemetry(MAPPER, ENABLED::get, Runnable::run).tracePayload(call, null, pro);
    }

    private static String traceId(LlmCall call) {
        return LenientJson.asText(span(payload(call, null)).path("traceId"));
    }

    private static JsonNode span(JsonNode payload) {
        return payload.path("resourceSpans").path(0).path("scopeSpans").path(0).path("spans").path(0);
    }

    private static Map<String, String> attributes(JsonNode payload) {
        JsonNode span = payload.has("resourceSpans") ? span(payload) : payload;
        Map<String, String> values = new LinkedHashMap<>();
        span.path("attributes").forEach(entry -> values.put(LenientJson.asText(entry.path("key")),
                LenientJson.asText(entry.path("value").path("stringValue"))));
        return values;
    }
}
