package com.acttub.actingapi.integration.llm;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import com.acttub.actingapi.integration.ai.AiCallKind;
import com.acttub.actingapi.integration.ai.AiGateway;
import com.acttub.actingapi.platform.json.LenientJson;

/** Python {@code acting_llm.openai_client.generate_text}의 Responses REST 동형 이식. */
@Component
public class OpenAiResponsesClient implements TextGenerator {

    private static final URI RESPONSES_URI =
            URI.create("https://api.openai.com/v1/responses");
    private static final Set<Integer> RETRY_STATUSES = Set.of(429, 503);

    /** 옵션 호출의 기본 응답 대기. 코치의 분류·답은 이 안에 든다. */
    static final Duration BOUNDED_TIMEOUT = Duration.ofSeconds(20);

    private final ObjectMapper objectMapper;
    private final OpenAiHttpTransport transport;
    private final OpenAiHttpTransport boundedTransport;
    /** {@link GenerationOptions#timeout()} 을 따로 둔 호출의 전송기 — 대기 시간마다 하나를 만들어 둔다. */
    private final Function<Duration, OpenAiHttpTransport> timedTransports;
    private final ConcurrentHashMap<Duration, OpenAiHttpTransport> byTimeout = new ConcurrentHashMap<>();
    private final AiGateway gateway;
    private final Function<String, String> environment;
    /** 이 클라이언트가 읽는 키 변수. 앞이 기능 전용 키, 뒤는 옛 공용 키(마이그레이션 대체). */
    private final String featureKeyName;

    static final String LEGACY_KEY = "OPENAI_API_KEY";

    /** 공용 키(OPENAI_API_KEY) 클라이언트. 기능은 {@link OpenAiTextGenerators} 가 내주는 전용 키 클라이언트로 부른다. */
    @Autowired
    public OpenAiResponsesClient(ObjectMapper objectMapper, AiGateway gateway) {
        this(objectMapper, LEGACY_KEY, gateway);
    }

    /** 기능 전용 키 변수를 지정한 클라이언트. 비어 있으면 OPENAI_API_KEY 로 대체한다. */
    OpenAiResponsesClient(ObjectMapper objectMapper, String featureKeyName, AiGateway gateway) {
        this(
                objectMapper,
                new RestClientOpenAiTransport(AiCallKind.OPENAI_DEFAULT.attemptTimeout()),
                new RestClientOpenAiTransport(BOUNDED_TIMEOUT),
                readTimeout -> new RestClientOpenAiTransport(BOUNDED_TIMEOUT, readTimeout),
                gateway,
                System::getenv,
                featureKeyName);
    }

    OpenAiResponsesClient(
            ObjectMapper objectMapper,
            OpenAiHttpTransport transport,
            AiGateway gateway,
            Function<String, String> environment) {
        this(objectMapper, transport, transport, timeout -> transport, gateway, environment, LEGACY_KEY);
    }

    OpenAiResponsesClient(
            ObjectMapper objectMapper,
            OpenAiHttpTransport transport,
            OpenAiHttpTransport boundedTransport,
            Function<Duration, OpenAiHttpTransport> timedTransports,
            AiGateway gateway,
            Function<String, String> environment) {
        this(objectMapper, transport, boundedTransport, timedTransports, gateway, environment, LEGACY_KEY);
    }

    OpenAiResponsesClient(
            ObjectMapper objectMapper,
            OpenAiHttpTransport transport,
            OpenAiHttpTransport boundedTransport,
            Function<Duration, OpenAiHttpTransport> timedTransports,
            AiGateway gateway,
            Function<String, String> environment,
            String featureKeyName) {
        this.featureKeyName = featureKeyName;
        this.objectMapper = objectMapper;
        this.transport = transport;
        this.boundedTransport = boundedTransport;
        this.timedTransports = timedTransports;
        this.gateway = gateway;
        this.environment = environment;
    }

    @Override
    public GeneratedText generate(String instructions, String input) {
        return generate(instructions, input, null);
    }

    @Override
    public GeneratedText generate(String instructions, String input, GenerationOptions options) {
        String apiKey = requiredApiKey();
        String model = options != null && options.model() != null ? options.model() : OpenAiModels.CHAT;
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", model);
        body.put("instructions", instructions);
        body.put("input", input);
        // 넣고 받은 글을 OpenAI 쪽에 남기지 않는다. 빼면 그쪽 기본값이 저장이다.
        body.put("store", false);
        if (options != null) {
            body.put("max_output_tokens", options.maxOutputTokens());
            body.putObject("reasoning").put("effort", options.reasoningEffort());
            if (options.schema() != null) {
                ObjectNode format = body.putObject("text").putObject("format");
                format.put("type", "json_schema").put("name", options.schemaName()).put("strict", true);
                format.set("schema", options.schema());
            }
        }

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + apiKey);
        headers.put("Content-Type", "application/json");
        OpenAiHttpRequest request = new OpenAiHttpRequest(RESPONSES_URI, headers, body);
        OpenAiHttpResponse response;
        try {
            // Routed stages own their bounded retry/fallback policy; avoid nested 120s retries.
            response = options == null
                    ? gateway.call(AiCallKind.OPENAI_DEFAULT, () -> transport.exchange(request),
                            answer -> RETRY_STATUSES.contains(answer.status()))
                    : transportFor(options).exchange(request);
        } catch (IOException failure) {
            throw new OpenAiConnectionException(failure);
        }
        if (response.status() < 200 || response.status() >= 300) {
            throw apiError(response.status(), "OpenAI 생성 실패");
        }

        JsonNode payload;
        try {
            payload = objectMapper.readTree(response.body());
        } catch (JacksonException exc) {
            throw new IllegalStateException("OpenAI 평문 응답을 읽지 못했습니다.", exc);
        }
        if (payload == null || !payload.isObject()) {
            throw new IllegalStateException("OpenAI 평문 응답을 읽지 못했습니다.");
        }
        if (options != null && payload.has("status") && !"completed".equals(LenientJson.asText(payload.path("status")))) {
            throw new IllegalStateException("OpenAI response did not complete");
        }

        List<JsonNode> contents = outputItems(payload);
        JsonNode direct = payload.get("output_text");
        String text = direct != null && direct.isString()
                ? direct.stringValue(null).strip()
                : contents.stream()
                        .filter(content -> "output_text".equals(LenientJson.asText(content.path("type"))))
                        .map(content -> content.path("text"))
                        .filter(JsonNode::isString)
                        .map(textNode -> textNode.stringValue(null))
                        .reduce("", String::concat)
                        .strip();
        if (text.isEmpty()) {
            String refusal = contents.stream()
                    .map(content -> content.get("refusal"))
                    .filter(value -> value != null && value.isString() && !value.stringValue(null).isEmpty())
                    .map(textNode -> textNode.stringValue(null))
                    .reduce((left, right) -> left + " " + right)
                    .orElse("");
            String detail = refusal.isEmpty() ? "" : " (" + refusal + ")";
            throw new IllegalStateException("OpenAI 평문 응답이 비었습니다" + detail + ".");
        }
        return new GeneratedText(text, tokenUsage(payload), model);
    }

    private OpenAiHttpTransport transportFor(GenerationOptions options) {
        return options.timeout() == null ? boundedTransport : byTimeout.computeIfAbsent(options.timeout(), timedTransports);
    }

    private String requiredApiKey() {
        String key = ApiKeys.firstNonBlank(value(featureKeyName), value(LEGACY_KEY));
        if (key.isEmpty()) {
            throw new IllegalStateException(
                    "OpenAI 호출에는 " + (LEGACY_KEY.equals(featureKeyName) ? "" : featureKeyName + " 또는 ") + LEGACY_KEY
                            + " 환경변수가 필요합니다.");
        }
        return key;
    }

    private String value(String name) {
        String value = environment.apply(name);
        return value == null ? "" : value.strip();
    }

    private static OpenAiStatusException apiError(int status, String context) {
        if (RETRY_STATUSES.contains(status)) {
            return new OpenAiStatusException(status,
                    context + ": 지금 AI가 붐빕니다. 잠시 뒤 다시 시도해 주세요.");
        }
        return new OpenAiStatusException(status,
                context + ": OpenAI가 HTTP " + status + "로 응답했습니다.");
    }

    private static List<JsonNode> outputItems(JsonNode payload) {
        JsonNode output = payload.get("output");
        if (output == null || !output.isArray()) {
            return List.of();
        }
        return java.util.stream.StreamSupport.stream(output.spliterator(), false)
                .filter(JsonNode::isObject)
                .map(item -> item.get("content"))
                .filter(content -> content != null && content.isArray())
                .flatMap(content -> java.util.stream.StreamSupport.stream(content.spliterator(), false))
                .filter(JsonNode::isObject)
                .toList();
    }

    private static TokenUsage tokenUsage(JsonNode payload) {
        JsonNode usage = payload.get("usage");
        int prompt = integer(usage, "input_tokens");
        int completion = integer(usage, "output_tokens");
        JsonNode totalNode = usage == null ? null : usage.get("total_tokens");
        int total = totalNode != null && totalNode.isIntegralNumber()
                ? LenientJson.intValue(totalNode)
                : prompt + completion;
        return new TokenUsage(prompt, completion, total);
    }

    private static int integer(JsonNode parent, String field) {
        if (parent == null || !parent.isObject()) {
            return 0;
        }
        JsonNode value = parent.get(field);
        return value != null && value.isIntegralNumber() ? LenientJson.intValue(value) : 0;
    }
}
