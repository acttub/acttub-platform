package com.acttub.actingapi.integration.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.coaching.report.app.ReportEngine;
import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.observability.LlmTokens;
import com.acttub.actingapi.support.RecordingLlmTelemetry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 다시 보낸 OpenAI 호출이 Langfuse 기록 한 건으로 남는지(SOMA-1322). 기능(노트)에서 실제 클라이언트까지 잇고 전송기만 가짜다.
 */
class OpenAiRetryTelemetryTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID PRACTICE = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
    private static final String REPORT = """
            {"report_type":"analysis","title":"제목","actor_discovery":"발견",
             "line_meaning":"의미","timing_reason":"이유","target_effect":"효과",
             "next_take":{"direction":"방향","tested":false},"acting_caution":"주의",
             "evidence":["근거"],"uncertainties":[]}""";

    private final RecordingLlmTelemetry telemetry = new RecordingLlmTelemetry();
    private final List<Duration> waits = new ArrayList<>();

    @Test
    void answerAfterABusyReplyIsOneRecordWithTheAnswersModelAndTokens() throws Exception {
        StubTransport transport = new StubTransport(busy(429), answer(REPORT, 10, 20, 30));

        JsonNode report = generate(transport);

        assertThat(report.path("title").stringValue()).isEqualTo("제목");
        assertThat(transport.sent).isEqualTo(2);
        assertThat(waits).containsExactly(Duration.ofSeconds(1));
        assertThat(telemetry.calls()).singleElement().satisfies(call -> {
            assertThat(call.step()).isEqualTo(LlmStep.REPORT);
            assertThat(call.practiceSessionId()).isEqualTo(PRACTICE);
            assertThat(call.userId()).isEqualTo(USER);
            assertThat(call.model()).isEqualTo(OpenAiModels.CHAT);
            assertThat(call.output()).isEqualTo(REPORT);
            assertThat(call.tokens()).isEqualTo(LlmTokens.of(10, 20, 30));
            assertThat(call.failed()).isFalse();
        });
    }

    @Test
    void busyToTheLastTryIsOneFailedRecordNamingTheStatusFailure() {
        StubTransport transport = new StubTransport(busy(503), busy(503), busy(503), busy(503));

        assertThatThrownBy(() -> generate(transport)).isInstanceOf(OpenAiStatusException.class);

        assertThat(transport.sent).isEqualTo(4);
        assertThat(telemetry.calls()).singleElement().satisfies(call -> {
            assertThat(call.errorMessage()).isEqualTo("OpenAiStatusException");
            assertThat(call.model()).isEmpty();
            assertThat(call.tokens()).isEqualTo(LlmTokens.unknown());
        });
    }

    @Test
    void lostConnectionToTheLastTryIsOneFailedRecordNamingTheConnectionFailure() {
        StubTransport transport = new StubTransport(
                new IOException("1"), new IOException("2"), new IOException("3"), new IOException("4"));

        assertThatThrownBy(() -> generate(transport)).isInstanceOf(OpenAiConnectionException.class);

        assertThat(transport.sent).isEqualTo(4);
        assertThat(telemetry.calls()).singleElement()
                .satisfies(call -> assertThat(call.errorMessage()).isEqualTo("OpenAiConnectionException"));
    }

    private JsonNode generate(StubTransport transport) throws Exception {
        OpenAiResponsesClient client = new OpenAiResponsesClient(
                MAPPER, transport, waits::add, name -> "OPENAI_API_KEY".equals(name) ? "k" : null);
        return new ReportEngine(client, MAPPER, telemetry).generateReport(
                "analysis",
                MAPPER.readTree("""
                        {"observations":[{"start_ms":0,"end_ms":100,"label":"멈춘다","confidence":0.9}],
                         "uncertainties":["얼굴은 안 보임"]}"""),
                MAPPER.readTree("{\"blocked_point\":\"대사 의미\"}"),
                true, "handoff", null, null, PRACTICE, USER);
    }

    private static OpenAiHttpResponse busy(int status) {
        return new OpenAiHttpResponse(status, "{}");
    }

    private static OpenAiHttpResponse answer(String text, int input, int output, int total) {
        var body = MAPPER.createObjectNode().put("output_text", text);
        body.putObject("usage").put("input_tokens", input).put("output_tokens", output).put("total_tokens", total);
        return new OpenAiHttpResponse(200, body.toString());
    }

    private static final class StubTransport implements OpenAiHttpTransport {
        private final Deque<Object> results = new ArrayDeque<>();
        private int sent;

        StubTransport(Object... results) {
            this.results.addAll(List.of(results));
        }

        @Override
        public OpenAiHttpResponse exchange(OpenAiHttpRequest request) throws IOException {
            sent++;
            Object result = results.removeFirst();
            if (result instanceof IOException failure) {
                throw failure;
            }
            return (OpenAiHttpResponse) result;
        }
    }
}
