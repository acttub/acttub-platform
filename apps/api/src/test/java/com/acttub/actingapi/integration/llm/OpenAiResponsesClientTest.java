package com.acttub.actingapi.integration.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import com.acttub.actingapi.integration.ai.AiCallKind;
import com.acttub.actingapi.integration.ai.AiGateway;
import com.acttub.actingapi.platform.json.LenientJson;

class OpenAiResponsesClientTest {
    private static final String KEY = "OPENAI_MEMORY_API_KEY";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    void sendsExactGoldenRequestWithDefaultModel() throws Exception {
        StubTransport transport = new StubTransport(response(200, """
                {"output_text":"  답변  ","usage":{"input_tokens":11,"output_tokens":7,"total_tokens":18}}
                """));
        OpenAiResponsesClient client = client(transport, Map.of(KEY, "secret"));

        GeneratedText generated = client.generate("시스템", "입력 문자열");

        assertThat(generated).isEqualTo(
                new GeneratedText("답변", new TokenUsage(11, 7, 18), OpenAiModels.CHAT));
        OpenAiHttpRequest request = transport.requests.getFirst();
        assertThat(request.uri()).isEqualTo(URI.create("https://api.openai.com/v1/responses"));
        assertThat(request.headers()).containsExactly(
                Map.entry("Authorization", "Bearer secret"),
                Map.entry("Content-Type", "application/json"));
        assertThat(request.body().propertyNames().iterator()).toIterable()
                .containsExactly("model", "instructions", "input", "store");
        assertThat(request.body()).isEqualTo(OBJECT_MAPPER.readTree("""
                {"model":"gpt-6-luna","instructions":"시스템","input":"입력 문자열","store":false}
                """));
        assertThat(AiCallKind.OPENAI_DEFAULT.attemptTimeout()).isEqualTo(Duration.ofSeconds(120));
    }

    @Test
    void readsFallbackOutputItemsAndRefusal() {
        StubTransport transport = new StubTransport(response(200, """
                {"output":[{"content":[
                  {"type":"output_text","text":" 첫째 "},
                  {"type":"ignored","text":"무시"},
                  {"type":"output_text","text":"둘째"}
                ]}]}
                """));
        assertThat(client(transport, Map.of(KEY, "k")).generate("s", "p").text())
                .isEqualTo("첫째 둘째");

        StubTransport refusal = new StubTransport(response(200, """
                {"output":[{"content":[{"type":"refusal","refusal":"정책상 거절"}]}]}
                """));
        assertThatThrownBy(() -> client(refusal, Map.of(KEY, "k")).generate("s", "p"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI 평문 응답이 비었습니다 (정책상 거절).");
    }

    @Test
    void retriesOnly429And503FourTimesWithOneTwoFourSecondBackoff() {
        StubTransport transport = new StubTransport(
                response(429, "{}"), response(503, "{}"), response(429, "{}"),
                response(200, "{\"output_text\":\"성공\"}"));
        List<Duration> sleeps = new ArrayList<>();

        GeneratedText result = new OpenAiResponsesClient(
                OBJECT_MAPPER, transport, transport, timeout -> transport, new AiGateway(sleeps::add),
                Map.of(KEY, "k")::get, KEY).generate("s", "p");

        assertThat(result.text()).isEqualTo("성공");
        assertThat(transport.requests).hasSize(4);
        assertThat(sleeps).containsExactly(
                Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4));
    }

    @Test
    void doesNotRetryOtherHttpStatusesAndUsesExactErrors() {
        StubTransport other = new StubTransport(response(500, "{}"));
        assertThatThrownBy(() -> client(other, Map.of(KEY, "k")).generate("s", "p"))
                .hasMessage("OpenAI 생성 실패: OpenAI가 HTTP 500로 응답했습니다.");
        assertThat(other.requests).hasSize(1);

        StubTransport busy = new StubTransport(
                response(429, "{}"), response(429, "{}"),
                response(429, "{}"), response(429, "{}"));
        assertThatThrownBy(() -> client(busy, Map.of(KEY, "k")).generate("s", "p"))
                .hasMessage("OpenAI 생성 실패: 지금 AI가 붐빕니다. 잠시 뒤 다시 시도해 주세요.");
        assertThat(busy.requests).hasSize(4);
    }

    @Test
    void retriesConnectionErrorsButPropagatesTheFourth() {
        StubTransport transport = new StubTransport(
                new IOException("one"), new IOException("two"),
                new IOException("three"), new IOException("four"));

        assertThatThrownBy(() -> client(transport, Map.of(KEY, "k")).generate("s", "p"))
                .isInstanceOf(OpenAiConnectionException.class)
                .hasCauseInstanceOf(IOException.class)
                .hasRootCauseMessage("four");
        assertThat(transport.requests).hasSize(4);
    }

    @Test
    void readsConfigurationAtCallTimeAndDoesNotRequireKeyAtBoot() {
        StubTransport transport = new StubTransport(response(200, "{\"output_text\":\"ok\"}"));
        OpenAiResponsesClient client = client(transport, Map.of());

        assertThatThrownBy(() -> client.generate("s", "p"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OpenAI 호출에는 OPENAI_MEMORY_API_KEY 환경변수가 필요합니다.");
        assertThat(transport.requests).isEmpty();
    }

    @Test
    void keyIsResolvedWhenGenerateIsCalled() {
        StubTransport transport = new StubTransport(response(200, "{\"output_text\":\"ok\"}"));
        AtomicReference<String> key = new AtomicReference<>();
        OpenAiResponsesClient client = new OpenAiResponsesClient(
                OBJECT_MAPPER,
                transport,
                transport,
                timeout -> transport,
                new AiGateway(duration -> {}),
                name -> KEY.equals(name) ? key.get() : "ignored-model",
                KEY);
        key.set("late-key");

        client.generate("s", "p");

        assertThat(LenientJson.asText(transport.requests.getFirst().body().path("model")))
                .isEqualTo(OpenAiModels.CHAT);
    }

    private static OpenAiResponsesClient client(
            StubTransport transport, Map<String, String> environment) {
        return new OpenAiResponsesClient(
                OBJECT_MAPPER, transport, transport, timeout -> transport, new AiGateway(duration -> {}), environment::get, KEY);
    }

    @Test
    void stageOptionsPinLunaAndUseStrictRouteSchemaWithoutChangingDefaultModel() {
        StubTransport transport = new StubTransport(response(200, "{\"status\":\"completed\",\"output_text\":\"{}\"}"),
                response(200, "{\"output_text\":\"regular\"}"));
        var client = client(transport, Map.of(KEY, "secret", "OPENAI_CHAT_MODEL", "ignored-model"));
        var schema = StructuredJson.parse("{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{},\"required\":[]}");
        var routed = client.generate("classifier", "data", new GenerationOptions("gpt-5.6-luna", "low", 512, "route", schema));
        client.generate("regular", "data");
        assertThat(routed.model()).isEqualTo("gpt-5.6-luna");
        JsonNode body = transport.requests.getFirst().body();
        assertThat(LenientJson.asText(body.path("model"))).isEqualTo("gpt-5.6-luna");
        assertThat(LenientJson.asBoolean(body.path("store"), true)).isFalse();
        assertThat(LenientJson.asText(body.path("reasoning").path("effort"))).isEqualTo("low");
        assertThat(LenientJson.asBoolean(body.path("text").path("format").path("strict"))).isTrue();
        assertThat(body.path("text").path("format").path("schema")).isEqualTo(schema);
        assertThat(LenientJson.asText(transport.requests.getLast().body().path("model"))).isEqualTo(OpenAiModels.CHAT);
    }

    @Test
    void boundedStagesDoNotHideIncompleteOutputOrMultiplyRetries() {
        var options = new GenerationOptions("gpt-5.6-luna", "low", 512, null, null);
        StubTransport partial = new StubTransport(response(200, "{\"status\":\"incomplete\",\"output_text\":\"{\\\"route\\\":\\\"understand_scene\\\"}\"}"));
        assertThatThrownBy(() -> client(partial, Map.of(KEY, "secret")).generate("s", "i", options))
                .hasMessageContaining("did not complete");
        StubTransport busy = new StubTransport(response(503, "{}"));
        assertThatThrownBy(() -> client(busy, Map.of(KEY, "secret")).generate("s", "i", options))
                .isInstanceOf(IllegalStateException.class);
        assertThat(busy.requests).hasSize(1);
    }

    @Test
    void optionsWithTheirOwnTimeoutUseATransportBuiltOnceForThatTimeout() {
        StubTransport bounded = new StubTransport(response(200, "{\"status\":\"completed\",\"output_text\":\"짧게\"}"));
        StubTransport slow = new StubTransport(response(200, "{\"status\":\"completed\",\"output_text\":\"길게\"}"),
                response(200, "{\"status\":\"completed\",\"output_text\":\"또 길게\"}"));
        List<Duration> built = new ArrayList<>();
        OpenAiResponsesClient client = new OpenAiResponsesClient(OBJECT_MAPPER, bounded, bounded, timeout -> {
            built.add(timeout);
            return slow;
        }, new AiGateway(duration -> {}), Map.of(KEY, "k")::get, KEY);
        var patient = new GenerationOptions("gpt-6-luna", "low", 128_000, null, null, Duration.ofSeconds(90));

        assertThat(client.generate("s", "i", new GenerationOptions("gpt-5.6-luna", "low", 512, null, null)).text()).isEqualTo("짧게");
        assertThat(client.generate("s", "i", patient).text()).isEqualTo("길게");
        assertThat(client.generate("s", "i", patient).text()).as("같은 대기 시간은 전송기를 다시 만들지 않는다").isEqualTo("또 길게");
        assertThat(built).containsExactly(Duration.ofSeconds(90));
        assertThat(slow.requests).hasSize(2);
        assertThat(LenientJson.asText(slow.requests.getLast().body().path("model"))).isEqualTo("gpt-6-luna");
    }

    @Test
    void onlyBusyAndServerFailuresAreRetryable() {
        var options = new GenerationOptions("gpt-6-luna", "low", 512, null, null, Duration.ofSeconds(90));
        StubTransport transport = new StubTransport(response(503, "{}"), response(429, "{}"), response(400, "{}"));
        OpenAiResponsesClient client = new OpenAiResponsesClient(OBJECT_MAPPER, transport, transport, timeout -> transport,
                new AiGateway(duration -> {}), Map.of(KEY, "k")::get, KEY);

        assertThatThrownBy(() -> client.generate("s", "i", options)).isInstanceOfSatisfying(OpenAiStatusException.class, failure -> {
            assertThat(failure.retryable()).isTrue();
        });
        assertThatThrownBy(() -> client.generate("s", "i", options)).isInstanceOfSatisfying(OpenAiStatusException.class, failure -> {
            assertThat(failure.retryable()).isTrue();
        });
        assertThatThrownBy(() -> client.generate("s", "i", options)).isInstanceOfSatisfying(OpenAiStatusException.class, failure -> {
            assertThat(failure.retryable()).isFalse();
            assertThat(failure).hasMessage("OpenAI 생성 실패: OpenAI가 HTTP 400로 응답했습니다.");
        });
        assertThat(transport.requests).hasSize(3);
    }

    private static OpenAiHttpResponse response(int status, String body) {
        return new OpenAiHttpResponse(status, body);
    }

    private static final class StubTransport implements OpenAiHttpTransport {
        private final Deque<Object> results = new ArrayDeque<>();
        private final List<OpenAiHttpRequest> requests = new ArrayList<>();

        StubTransport(Object... results) {
            this.results.addAll(List.of(results));
        }

        @Override
        public OpenAiHttpResponse exchange(OpenAiHttpRequest request) throws IOException {
            requests.add(request);
            Object result = results.removeFirst();
            if (result instanceof IOException exception) {
                throw exception;
            }
            return (OpenAiHttpResponse) result;
        }
    }
}
