package com.acttub.actingapi.platform.observability;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import com.acttub.actingapi.platform.http.RestClients;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * {@link LlmTelemetry} 의 Langfuse 구현. 바깥 수탁사인 Langfuse Cloud 로 보내고, 28일이 지난 기록은
 * {@link LangfuseRetentionScheduler} 가 이 클래스로 지운다.
 *
 * <p><b>왜 SDK 를 안 쓰나</b> — Langfuse 에는 추적을 보내는 Java SDK 가 없고, 공식 경로가
 * OpenTelemetry 로 {@code /api/public/otel/v1/traces} 에 보내는 것이다. 그런데 우리 호출
 * 지점은 여섯이고 전부 우리가 직접 REST 로 부르는 자리라 자동 계측이 잡아 줄 것이 없다 —
 * SDK 를 넣어도 기록은 손으로 만든다. 그래서 의존성을 늘리지 않고 OTLP 의 JSON 을 직접
 * 조립해 보낸다. 형태가 틀리면 조용히 안 들어가므로 {@code LangfuseTelemetryTest} 가
 * 그 형태를 고정한다.
 *
 * <p><b>기록을 묶는 방법</b> — OTLP 의 추적 ID 는 16바이트이고 UUID 도 정확히 16바이트다.
 * 연습 세션 UUID 를 그대로 추적 ID 로 쓴다. 그러면 워커에서 도는 관찰과 요청에서 도는
 * 코치 턴이 며칠 떨어져 있어도 같은 기록에 모인다 — 호출 맥락을 코드로 실어 나를 필요가
 * 없다.
 *
 * <p><b>절대 막지 않는다</b> — 전송은 작은 스레드 풀에 맡기고 큐가 차면 버린다. 관측을
 * 잃는 것이 배우를 기다리게 하는 것보다 낫다. 던지지도 않는다(Port 계약).
 *
 * <p><b>기능과 Pro 여부(SOMA-1331)</b> — 호출마다 그 단계의 기능 이름(스펙 id)과 회원의 Pro 여부를 단다. Pro 여부는
 * 보내는 일꾼에서 {@link LlmProStatus} 로 묻는다 — 부르는 쪽은 기다리지 않는다. 처리방침이 원문 기록을 적지 않은
 * 기능({@link LlmFeature#recordsContent()} 이 거짓)은 입력·출력·회원 번호·세션 번호를 싣지 않고, 기능·날짜(UTC)로 만든
 * 열쇠의 기록 하나에 모은다.
 */
@Component
public class LangfuseTelemetry implements LlmTelemetry {

    private static final Logger LOG = LoggerFactory.getLogger(LangfuseTelemetry.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    /** 큐 길이. 넘치면 버린다 — 관측이 밀렸다고 메모리를 먹으면 안 된다. */
    private static final int QUEUE_CAPACITY = 500;

    /** 버린 것을 매번 찍으면 로그가 그것으로 덮인다. 이 수마다 한 번만 알린다. */
    private static final long DROP_LOG_INTERVAL = 100;
    /**
     * Langfuse 가 받는 환경 이름: 소문자·숫자·하이픈·밑줄 40자 이내, langfuse 로 시작 금지.
     * 규칙을 어긴 값을 그대로 실으면 수집이 거절돼 기록이 통째로 사라진다.
     */
    private static final Pattern TRACING_ENVIRONMENT = Pattern.compile("[a-z0-9_-]{1,40}");

    private final String host;
    private final String authorization;
    private final boolean enabled;
    private final RestClient client;
    private final ObjectMapper mapper;
    private final Executor sender;
    private final String tracingEnvironment;
    private final AtomicLong dropped = new AtomicLong();
    /** 회원 id → Pro 여부. 모르면 null. */
    private final Function<UUID, Boolean> proStatus;
    /** (프롬프트 이름, 본문 해시) → Langfuse 버전. 알아낸 것만 담는다 — 실패는 담지 않는다. */
    private final Map<String, Integer> promptVersions = new ConcurrentHashMap<>();

    @Autowired
    public LangfuseTelemetry(ObjectMapper mapper, ObjectProvider<LlmProStatus> proStatus) {
        this(mapper, System::getenv, defaultSender(), LangfuseTelemetry::defaultClient, userId -> {
            LlmProStatus status = proStatus.getIfAvailable();
            return status == null ? null : status.pro(userId);
        });
    }

    LangfuseTelemetry(ObjectMapper mapper, Function<String, String> environment, Executor sender) {
        this(mapper, environment, sender, LangfuseTelemetry::defaultClient);
    }

    LangfuseTelemetry(
            ObjectMapper mapper, Function<String, String> environment, Executor sender,
            Supplier<RestClient> clientFactory) {
        this(mapper, environment, sender, clientFactory, userId -> null);
    }

    LangfuseTelemetry(
            ObjectMapper mapper, Function<String, String> environment, Executor sender,
            Supplier<RestClient> clientFactory, Function<UUID, Boolean> proStatus) {
        this.mapper = mapper;
        this.sender = sender;
        this.proStatus = proStatus;
        String configuredHost = value(environment, "LANGFUSE_HOST");
        String publicKey = value(environment, "LANGFUSE_PUBLIC_KEY");
        String secretKey = value(environment, "LANGFUSE_SECRET_KEY");
        this.host = trimTrailingSlash(configuredHost);
        this.enabled = !host.isEmpty() && !publicKey.isEmpty() && !secretKey.isEmpty();
        this.authorization = enabled ? basic(publicKey, secretKey) : "";
        this.client = enabled ? clientFactory.get() : null;
        this.tracingEnvironment = tracingEnvironment(value(environment, "LANGFUSE_TRACING_ENVIRONMENT"));
        if (!enabled) {
            // 설정이 비면 통째로 꺼진다. dev 나 로컬에서 관측 없이 돌리는 정상 상태이므로
            // 경고가 아니라 알림으로 남긴다.
            LOG.info("LLM 관측이 꺼져 있다 (LANGFUSE_HOST·키가 비었다)");
        }
    }

    /** 원문 기록은 묶는 열쇠(연습 세션 등)가 없으면 남기지 않는다. 계량 기록은 열쇠를 쓰지 않으므로 늘 남긴다. */
    @Override
    public void record(LlmCall call) {
        if (!enabled || call == null
                || call.step().feature().recordsContent() && call.practiceSessionId() == null) {
            return;
        }
        // 버전 확인과 Pro 여부도 일꾼 안에서 묻는다 — 부르는 쪽은 기다리지 않는다.
        submit(() -> post("/api/public/otel/v1/traces",
                tracePayload(call, promptVersion(call.prompt()), pro(call.userId()))), "record");
    }

    /** 묻지 못하면 null — 기록은 Pro 여부 없이 나간다. */
    private Boolean pro(UUID userId) {
        if (userId == null) {
            return null;
        }
        try {
            return proStatus.apply(userId);
        } catch (RuntimeException failure) {
            LOG.warn("LLM 관측의 Pro 여부 확인 실패: {}", failure.getClass().getSimpleName());
            return null;
        }
    }

    @Override
    public void score(LlmScore score) {
        if (!enabled || score == null || score.practiceSessionId() == null) {
            return;
        }
        submit(() -> post("/api/public/scores", scorePayload(score)), "score");
    }

    // --- 보내기 -------------------------------------------------------------

    private void submit(Runnable task, String what) {
        try {
            sender.execute(() -> {
                try {
                    task.run();
                } catch (Exception failure) {
                    // 조립도 일꾼 안에서 한다. 직렬화 실패가 일꾼 밖으로 새지 않게 묶는다.
                    LOG.warn("LLM 관측 조립 실패 ({}): {}", what, failure.getClass().getSimpleName());
                }
            });
        } catch (RuntimeException rejected) {
            long count = dropped.incrementAndGet();
            if (count % DROP_LOG_INTERVAL == 1) {
                LOG.warn("LLM 관측 전송을 버렸다 ({}), 누적 {}건", what, count);
            }
        }
    }

    private void post(String path, JsonNode body) {
        try {
            client.post()
                    .uri(host + path)
                    .header("Authorization", authorization)
                    .header("Content-Type", "application/json")
                    // v4 수집 경로를 고른다. 속성 매핑은 공식 OTel 문서가 정본이다.
                    // https://langfuse.com/integrations/native/opentelemetry/migration-to-v4
                    .headers(headers -> {
                        if (path.equals("/api/public/otel/v1/traces")) {
                            headers.set("x-langfuse-ingestion-version", "4");
                        }
                    })
                    .body(mapper.writeValueAsString(body))
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception failure) {
            // 예외 메시지에는 인증값·응답 본문·주소가 섞일 수 있어 종류만 남긴다.
            LOG.warn("LLM 관측 전송 실패 ({}): {}", path, failure.getClass().getSimpleName());
        }
    }

    // --- 보관 기간 (SOMA-1160) ------------------------------------------------

    /** 지우기 API 가 한 요청에 받는 기록 수의 최대. 무료 요금제는 지우기 요청이 하루 50번이라 한 회차에 한 번만 보낸다. */
    static final int DELETE_LIMIT = 1_000;

    /** 관찰 목록 한 쪽의 최대 크기. */
    private static final int OBSERVATION_PAGE = 1_000;

    /** 한 회차에 읽는 쪽 수 상한. 읽기 API 는 분당 30번이다. 하루 관찰은 천 건 안팎이라 한두 쪽이면 된다. */
    static final int MAX_OBSERVATION_PAGES = 10;

    /**
     * {@code cutoff} 전에 시작한 관찰이 있는 기록을 지우고, 지우라고 보낸 기록 수를 낸다. 꺼져 있으면 아무것도 하지 않는다.
     *
     * <p>지울 기록 id 는 Langfuse 의 관찰 목록(v2)에서 얻는다. 우리 DB 로 만들지 않는 까닭은 기록 id 가 연습 세션·나누기 작업처럼
     * 여러 표의 id 이고, 탈퇴나 연습 삭제로 그 행이 지워지면 id 를 다시 얻을 수 없어서다. 무엇이 남아 있는지는 Langfuse 만 안다.
     * v4 공개 API 에는 기록 목록이 없어 관찰을 읽어 기록 id 를 모은다. 기록을 지우면 그 아래 관찰·점수도 함께 지워진다(비동기, 보통 15분 안).
     *
     * <p>환경으로 거르지 않는다. dev·운영이 한 프로젝트라 어느 서버든 하나만 돌아도 보관 기간이 지켜진다. 두 서버가 같은 기록을 지워도
     * 결과는 같다.
     *
     * <p>계량 기록은 하루치 관찰이 기록 하나에 모여, 관찰 목록에서 찾으면 그 관찰들이 읽기 상한을 먹고 원문 기록을 못 찾게 한다. 그래서
     * 이 서버 환경의 계량 기록은 id 를 계산해 있는지만 묻고, 28일 창에 들어오기 하루 전({@code cutoff} 다음 날짜)에 같은 요청의 앞자리에
     * 넣어 지운다. 묻다 실패하거나 없는 날은 빼고 가며, 그 기록은 다음 날 관찰 목록에서 찾힌다.
     *
     * @throws RuntimeException 읽기나 지우기가 실패하면. 다음 회차가 남은 것을 다시 읽어 지운다.
     */
    public int deleteTracesStartedBefore(Instant cutoff) {
        if (!enabled) {
            return 0;
        }
        // 계량 기록을 앞에 둔다. 원문 기록이 상한을 채워도 계량 기록은 이 날에만 id 로 찾으므로 빠지면 다음 날 관찰 목록을 덮는다.
        Set<String> traceIds = new LinkedHashSet<>(meterTracesDueBy(cutoff.plus(Duration.ofDays(1))));
        int meters = traceIds.size();
        String cursor = null;
        for (int page = 0; page < MAX_OBSERVATION_PAGES && traceIds.size() - meters < DELETE_LIMIT; page++) {
            JsonNode body = observationsStartedBefore(cutoff, cursor);
            body.path("data").forEach(observation -> {
                JsonNode traceId = observation.path("traceId");
                if (traceId.isString() && !traceId.stringValue().isEmpty()) {
                    traceIds.add(traceId.stringValue());
                }
            });
            JsonNode next = body.path("meta").path("cursor");
            cursor = next.isString() && !next.stringValue().isEmpty() ? next.stringValue() : null;
            if (cursor == null) {
                break;
            }
        }
        List<String> batch = traceIds.stream().limit(DELETE_LIMIT).toList();
        if (cursor != null || traceIds.size() > DELETE_LIMIT) {
            LOG.warn("지울 Langfuse 기록이 한 회차 상한보다 많다. {}건만 지우고 나머지는 다음 회차에 지운다", batch.size());
        }
        if (batch.isEmpty()) {
            return 0;
        }
        ObjectNode request = mapper.createObjectNode();
        batch.forEach(request.putArray("traceIds")::add);
        client.method(HttpMethod.DELETE)
                .uri(URI.create(host + "/api/public/traces"))
                .header("Authorization", authorization)
                .header("Content-Type", "application/json")
                .body(mapper.writeValueAsString(request))
                .retrieve()
                .toBodilessEntity();
        LOG.info("{} 전에 시작한 Langfuse 기록 {}건을 지우라고 보냈다", cutoff, batch.size());
        return batch.size();
    }

    /** {@code day} 날짜(UTC)의 이 환경 계량 기록 가운데 Langfuse 에 있는 것의 id. 응답의 기록 id 가 물은 것과 같을 때만 있다고 본다. */
    private List<String> meterTracesDueBy(Instant day) {
        List<String> due = new ArrayList<>();
        for (LlmFeature feature : LlmFeature.values()) {
            if (feature.recordsContent()) {
                continue;
            }
            String traceId = traceId(meterTrace(tracingEnvironment, feature, day));
            try {
                String body = client.get()
                        .uri(URI.create(host + "/api/public/v2/observations?fields=core&limit=1&traceId=" + traceId))
                        .header("Authorization", authorization)
                        .retrieve()
                        .body(String.class);
                JsonNode found = body == null ? mapper.missingNode() : mapper.readTree(body).path("data").path(0);
                if (traceId.equals(found.path("traceId").asString(""))) {
                    due.add(traceId);
                }
            } catch (RuntimeException failure) {
                LOG.warn("Langfuse 계량 기록 확인 실패 ({}): {}", feature.id(), failure.getClass().getSimpleName());
            }
        }
        return due;
    }

    /** 관찰의 id·기록 id 만 읽는다({@code fields=core}). 입력·출력은 받지 않는다. */
    private JsonNode observationsStartedBefore(Instant cutoff, String cursor) {
        String query = "?fields=core&limit=" + OBSERVATION_PAGE
                + "&toStartTime=" + encodePathSegment(cutoff.toString())
                + (cursor == null ? "" : "&cursor=" + encodePathSegment(cursor));
        String body = client.get()
                .uri(URI.create(host + "/api/public/v2/observations" + query))
                .header("Authorization", authorization)
                .retrieve()
                .body(String.class);
        return body == null ? mapper.missingNode() : mapper.readTree(body);
    }

    // --- 프롬프트 버전 (SOMA-585) --------------------------------------------

    /**
     * 이 프롬프트 본문이 Langfuse 에서 몇 번째 버전인지. 모르면 null — 그러면 연결만 빠진다.
     *
     * <p>원본은 코드다. 여기서는 코드의 본문을 Langfuse 에 <b>맞춰 둘</b> 뿐이다: 같은 환경 라벨이
     * 가리키는 버전의 본문이 같으면 그 번호를 쓰고, 다르거나 없으면 그 라벨로 새 버전을 만든다.
     * 최신 버전과 비교하지 않는 이유 — dev 와 운영이 한 프로젝트를 써서, 두 환경의 본문이 다를 때
     * 서로 번갈아 새 버전을 만들게 된다.
     *
     * <p>알아낸 번호만 기억한다. 실패를 기억하면 Langfuse 가 살아난 뒤에도 영영 연결되지 않는다.
     */
    Integer promptVersion(LlmPrompt prompt) {
        if (prompt == null) {
            return null;
        }
        return promptVersions.computeIfAbsent(prompt.name() + "\n" + sha256(prompt.text()),
                ignored -> resolvePromptVersion(prompt));
    }

    private Integer resolvePromptVersion(LlmPrompt prompt) {
        String label = tracingEnvironment.isEmpty() ? "default" : tracingEnvironment;
        try {
            JsonNode current = currentPrompt(prompt.name(), label);
            if (current != null && current.path("version").isInt()
                    && prompt.text().equals(LenientJson.asText(current.path("prompt"), null))) {
                return LenientJson.asInt(current.path("version"));
            }
            ObjectNode create = mapper.createObjectNode();
            create.put("name", prompt.name());
            create.put("type", "text");
            create.put("prompt", prompt.text());
            create.putArray("labels").add(label);
            String created = client.post()
                    .uri(URI.create(host + "/api/public/v2/prompts"))
                    .header("Authorization", authorization)
                    .header("Content-Type", "application/json")
                    .body(mapper.writeValueAsString(create))
                    .retrieve()
                    .body(String.class);
            JsonNode version = mapper.readTree(created).path("version");
            return version.isInt() ? LenientJson.asInt(version) : null;
        } catch (Exception failure) {
            // 응답 본문에는 무엇이 섞였을지 모른다. 이름과 종류만 남긴다.
            LOG.warn("프롬프트 버전 확인 실패 ({}): {}", prompt.name(), failure.getClass().getSimpleName());
            return null;
        }
    }

    /** 그 라벨이 가리키는 버전. 없으면 null. */
    private JsonNode currentPrompt(String name, String label) throws Exception {
        try {
            String body = client.get()
                    .uri(URI.create(host + "/api/public/v2/prompts/" + encodePathSegment(name)
                            + "?label=" + encodePathSegment(label)))
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(String.class);
            return body == null ? null : mapper.readTree(body);
        } catch (HttpClientErrorException.NotFound missing) {
            return null;
        }
    }

    /** 이름의 {@code +} 같은 문자가 경로를 깨지 않게 한다. 공백은 {@code %20} 으로. */
    private static String encodePathSegment(String raw) {
        return URLEncoder.encode(raw, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    // --- OTLP 조립 ----------------------------------------------------------

    /**
     * OTLP/JSON 한 건. 바이트 필드(추적 ID·구간 ID)는 이 형식에서 16진수 문자열이고,
     * 나노초 시각은 64비트라 문자열로 싣는다 — 숫자로 실으면 큰 값이 깨진다.
     *
     * @param pro 회원의 Pro 여부. 모르면 null 이고 달지 않는다
     */
    JsonNode tracePayload(LlmCall call, Integer promptVersion, Boolean pro) {
        LlmFeature feature = call.step().feature();
        boolean content = feature.recordsContent();
        ObjectNode span = mapper.createObjectNode();
        span.put("traceId", traceId(content ? call.practiceSessionId() : meterTrace(tracingEnvironment, feature, call.startedAt())));
        span.put("spanId", randomSpanId());
        span.put("name", call.step().spanName());
        span.put("kind", 3); // CLIENT
        long startNanos = call.startedAt().getEpochSecond() * 1_000_000_000L
                + call.startedAt().getNano();
        span.put("startTimeUnixNano", Long.toString(startNanos));
        span.put("endTimeUnixNano", Long.toString(startNanos + call.took().toNanos()));

        ArrayNode attributes = span.putArray("attributes");
        attribute(attributes, "langfuse.trace.name", feature.area());
        if (content) {
            attribute(attributes, "langfuse.session.id", call.practiceSessionId().toString());
            if (call.userId() != null) {
                attribute(attributes, "langfuse.user.id", call.userId().toString());
            }
        }
        attribute(attributes, "langfuse.observation.type", "generation");
        if (content) {
            attribute(attributes, "langfuse.observation.input", call.input());
            attribute(attributes, "langfuse.observation.output", call.output());
        }
        if (call.model() != null && !call.model().isBlank()) {
            attribute(attributes, "langfuse.observation.model.name", call.model());
            attribute(attributes, "gen_ai.request.model", call.model());
        }
        if (!call.tokens().isUnknown()) {
            attribute(attributes, "langfuse.observation.usage_details", usage(call.tokens()));
        }
        if (call.cost() != null) {
            attribute(attributes, "langfuse.observation.cost_details",
                    mapper.createObjectNode().put("total", call.cost()).toString());
        }
        attribute(attributes, "langfuse.observation.metadata.step", call.step().name());
        attribute(attributes, "langfuse.observation.metadata.feature", feature.id());
        if (pro != null) {
            attribute(attributes, "langfuse.observation.metadata.pro", pro.toString());
        }
        call.metadata().forEach((key, metadataValue) ->
                attribute(attributes, "langfuse.observation.metadata." + key, metadataValue));
        if (call.prompt() != null) {
            // 이름은 늘 남긴다 — 버전을 못 알아내도 어느 프롬프트였는지로 걸러 볼 수 있다.
            attribute(attributes, "langfuse.observation.metadata.prompt", call.prompt().name());
            if (promptVersion != null) {
                attribute(attributes, "langfuse.observation.prompt.name", call.prompt().name());
                intAttribute(attributes, "langfuse.observation.prompt.version", promptVersion);
            }
        }

        ObjectNode status = span.putObject("status");
        if (call.failed()) {
            status.put("code", 2); // ERROR
            status.put("message", call.errorMessage());
            attribute(attributes, "langfuse.observation.level", "ERROR");
            attribute(attributes, "langfuse.observation.status_message", call.errorMessage());
        } else {
            status.put("code", 1); // OK
        }

        ObjectNode scopeSpans = mapper.createObjectNode();
        scopeSpans.putObject("scope").put("name", "acttub-api");
        scopeSpans.putArray("spans").add(span);

        ObjectNode resourceSpans = mapper.createObjectNode();
        ArrayNode resourceAttributes = resourceSpans.putObject("resource").putArray("attributes");
        attribute(resourceAttributes, "service.name", "acttub-api");
        // 구간마다 싣지 않고 자원에 한 번만 단다 — 한 프로세스는 한 환경에서만 돈다.
        attribute(resourceAttributes, "langfuse.environment", tracingEnvironment);
        resourceSpans.putArray("scopeSpans").add(scopeSpans);

        ObjectNode payload = mapper.createObjectNode();
        payload.putArray("resourceSpans").add(resourceSpans);
        return payload;
    }

    JsonNode scorePayload(LlmScore score) {
        ObjectNode payload = mapper.createObjectNode();
        payload.put("traceId", traceId(score.practiceSessionId()));
        payload.put("name", score.name());
        payload.put("dataType", score.dataType());
        if (score.value() instanceof Number number) {
            payload.put("value", number.doubleValue());
        } else {
            payload.put("value", String.valueOf(score.value()));
        }
        if (score.comment() != null && !score.comment().isBlank()) {
            payload.put("comment", score.comment());
        }
        return payload;
    }

    private void attribute(ArrayNode attributes, String key, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        ObjectNode entry = attributes.addObject();
        entry.put("key", key);
        entry.putObject("value").put("stringValue", value);
    }

    /** OTLP/JSON 의 64비트 정수는 문자열로 싣는다. */
    private void intAttribute(ArrayNode attributes, String key, long value) {
        ObjectNode entry = attributes.addObject();
        entry.put("key", key);
        entry.putObject("value").put("intValue", Long.toString(value));
    }

    private String usage(LlmTokens tokens) {
        ObjectNode node = mapper.createObjectNode();
        if (tokens.input() != null) {
            node.put("input", tokens.input());
        }
        if (tokens.output() != null) {
            node.put("output", tokens.output());
        }
        if (tokens.total() != null) {
            node.put("total", tokens.total());
        }
        // 캐시 적중분(SOMA-1063). input 에 이미 들어 있는 수라 따로 보는 칸이다 — 단가를 등록하지 않는다.
        if (tokens.cachedInput() != null) {
            node.put("input_cached", tokens.cachedInput());
        }
        if (tokens.inputCharacters() != null) {
            node.put("input_characters", tokens.inputCharacters());
        }
        if (tokens.inputUtf8Bytes() != null) {
            node.put("input_utf8_bytes", tokens.inputUtf8Bytes());
        }
        return node.toString();
    }

    /**
     * 계량 기록의 열쇠: 기능과 날짜(UTC)에서 만든 UUID. 회원·세션과 잇지 않고, 하루치를 기록 하나에 모아 Langfuse 사용 단위를
     * 줄인다. 28일 보관 삭제는 날짜마다 기록 하나를 지우면 된다. dev·운영이 한 프로젝트라 환경도 열쇠에 넣는다 — 빼면 두 환경의
     * 하루치가 한 기록에 섞인다.
     */
    static UUID meterTrace(String environment, LlmFeature feature, Instant startedAt) {
        return UUID.nameUUIDFromBytes(("acttub.llm-meter:" + environment + ":" + feature.id() + ":"
                + LocalDate.ofInstant(startedAt, ZoneOffset.UTC)).getBytes(StandardCharsets.UTF_8));
    }

    /** UUID 는 정확히 16바이트다 — 그대로 추적 ID 가 된다. */
    static String traceId(UUID id) {
        return String.format(
                "%016x%016x", id.getMostSignificantBits(), id.getLeastSignificantBits());
    }

    private static String randomSpanId() {
        return String.format("%016x", UUID.randomUUID().getMostSignificantBits());
    }

    private static String basic(String publicKey, String secretKey) {
        String raw = publicKey + ":" + secretKey;
        return "Basic " + Base64.getEncoder()
                .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static String value(Function<String, String> environment, String name) {
        String raw = environment.apply(name);
        return raw == null ? "" : raw.strip();
    }

    private static String tracingEnvironment(String raw) {
        if (raw.isEmpty()) {
            return "";
        }
        if (!TRACING_ENVIRONMENT.matcher(raw).matches() || raw.startsWith("langfuse")) {
            // 값 자체는 남기지 않는다 — 잘못 들어온 설정에 다른 값이 섞여 있을 수 있다.
            LOG.warn("LANGFUSE_TRACING_ENVIRONMENT 가 규칙에 안 맞아 무시한다"
                    + " (소문자·숫자·하이픈·밑줄 40자 이내, langfuse 로 시작 금지)");
            return "";
        }
        return raw;
    }

    private static String trimTrailingSlash(String raw) {
        return raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
    }

    private static RestClient defaultClient() {
        return RestClients.builder().requestFactory(timeoutFactory()).build();
    }

    private static org.springframework.http.client.ClientHttpRequestFactory timeoutFactory() {
        var factory = new org.springframework.http.client.JdkClientHttpRequestFactory(httpClient());
        factory.setReadTimeout(TIMEOUT);
        return factory;
    }

    /**
     * HTTP/1.1 로 고정한다. JDK 의 기본값은 HTTP/2 라서 {@code http://} 주소에는 업그레이드
     * 헤더(h2c)를 붙이는데, Langfuse 웹(Next.js)은 그것을 받으면 응답 없이 연결을 닫는다 —
     * 로그에는 "header parser received no bytes" 로만 남는다(2026-09-13 홈서버 Langfuse). Cloud 의
     * {@code https://} 주소에서는 이 문제가 없지만 기록 몇 건을 보내는 데 HTTP/2 로 얻을 것도 없어 그대로 둔다.
     */
    static java.net.http.HttpClient httpClient() {
        return java.net.http.HttpClient.newBuilder()
                .version(java.net.http.HttpClient.Version.HTTP_1_1)
                .connectTimeout(TIMEOUT)
                .build();
    }

    /**
     * 보내는 일꾼. 큐가 차면 새 일을 거절해 부르는 쪽이 버리게 한다 — 기다리게 하지 않는다.
     * 일꾼을 둘로 둔 이유는 하나가 느린 응답에 물려도 나머지가 돈다는 것뿐이다.
     */
    private static Executor defaultSender() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                1, 2, 60, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                runnable -> {
                    Thread thread = new Thread(runnable, "llm-telemetry");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    /** 시험이 쓰는 자리 — 설정이 실제로 꺼졌는지 본다. */
    boolean isEnabled() {
        return enabled;
    }

    /** 시험이 쓰는 자리 — 지금까지 버린 건수. */
    long droppedCount() {
        return dropped.get();
    }
}
