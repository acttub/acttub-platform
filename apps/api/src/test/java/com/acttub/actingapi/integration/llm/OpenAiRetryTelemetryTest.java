package com.acttub.actingapi.integration.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.coaching.memory.ActorMemoryUpdateWorker;
import com.acttub.actingapi.coaching.memory.ActorMemoryUpdates;
import com.acttub.actingapi.coaching.memory.MemoryExtractor;
import com.acttub.actingapi.coaching.memory.MemoryUpdateMaterial;
import com.acttub.actingapi.integration.ai.AiGateway;
import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.observability.LlmTokens;
import com.acttub.actingapi.support.RecordingFailureReporter;
import com.acttub.actingapi.support.RecordingLlmTelemetry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class OpenAiRetryTelemetryTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID PRACTICE = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
    private static final String FIELDS = "{\"goal\":{\"value\":\"문 앞에서 멈추지 않기\",\"source\":\"actor_words\"}}";

    private final RecordingLlmTelemetry telemetry = new RecordingLlmTelemetry();
    private final List<Duration> waits = new ArrayList<>();

    @Test
    void answerAfterABusyReplyIsOneRecordWithTheAnswersModelAndTokens() {
        StubTransport transport = new StubTransport(busy(429), answer(FIELDS, 10, 20, 30));

        updateMemory(transport);

        assertThat(transport.sent).isEqualTo(2);
        assertThat(waits).containsExactly(Duration.ofSeconds(1));
        assertThat(telemetry.calls()).singleElement().satisfies(call -> {
            assertThat(call.step()).isEqualTo(LlmStep.MEMORY_EXTRACTION);
            assertThat(call.practiceSessionId()).isEqualTo(PRACTICE);
            assertThat(call.userId()).isEqualTo(USER);
            assertThat(call.model()).isEqualTo(OpenAiModels.CHAT);
            assertThat(call.output()).isEqualTo(FIELDS);
            assertThat(call.tokens()).isEqualTo(LlmTokens.of(10, 20, 30));
            assertThat(call.failed()).isFalse();
        });
    }

    /** 한 번 부르는 동안의 시도 넷은 기록 하나다. */
    @Test
    void busyToTheLastTryIsOneFailedRecordNamingTheStatusFailure() {
        StubTransport transport = new StubTransport(busy(503), busy(503), busy(503), busy(503));

        updateMemory(transport);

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

        updateMemory(transport);

        assertThat(transport.sent).isEqualTo(4);
        assertThat(telemetry.calls()).singleElement()
                .satisfies(call -> assertThat(call.errorMessage()).isEqualTo("OpenAiConnectionException"));
    }

    /** 배우 기억 갱신 하나를 돌린다. */
    private void updateMemory(StubTransport transport) {
        OpenAiResponsesClient client = new OpenAiResponsesClient(
                MAPPER, transport, transport, timeout -> transport, new AiGateway(waits::add),
                Map.of("OPENAI_MEMORY_API_KEY", "k")::get, "OPENAI_MEMORY_API_KEY");
        var reporter = new RecordingFailureReporter();
        ActorMemoryUpdates updates = mock(ActorMemoryUpdates.class);
        when(updates.claim(any(), any(), any())).thenReturn(new ActorMemoryUpdates.Claimed(UUID.randomUUID(), USER, PRACTICE, 0));
        when(updates.material(PRACTICE)).thenReturn(new MemoryUpdateMaterial(USER, PRACTICE, "목표", "분석", "캐릭터 분석", null,
                List.of(), List.of("문이 무거워요"), List.of()));
        new ActorMemoryUpdateWorker(updates, new MemoryExtractor(reporter), userId -> null, client, Clock.systemUTC(), reporter, telemetry)
                .runOnce();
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
