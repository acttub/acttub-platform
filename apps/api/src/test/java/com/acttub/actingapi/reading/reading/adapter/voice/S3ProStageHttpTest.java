package com.acttub.actingapi.reading.reading.adapter.voice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import com.acttub.actingapi.reading.reading.app.VoiceStage;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** S3 Pro 단계 어댑터의 요청 모양과 응답 처리(cloud-voice.md 「엔진과 단계」). 상대는 이 시험이 띄운 로컬 HTTP 서버다. */
class S3ProStageHttpTest {
    private static final String KEY = "test-only-key-1234";
    private static final Instant NOW = Instant.parse("2026-12-16T03:00:30Z");
    private static final byte[] MP3 = {'I', 'D', '3', 4, 0};
    private static final byte[] PCM = {1, 0, 2, 0};

    private final ObjectMapper json = new ObjectMapper();
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final List<byte[]> decoded = new CopyOnWriteArrayList<>();
    private volatile Reply reply = exchange -> send(exchange, 200, Map.of(), MP3);
    private HttpServer server;
    private URI base;

    record Received(String method, String path, Map<String, List<String>> headers, JsonNode body) {}

    interface Reply {
        void answer(HttpExchange exchange) throws IOException;
    }

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            received.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    Map.copyOf(exchange.getRequestHeaders()), json.readTree(exchange.getRequestBody())));
            reply.answer(exchange);
        });
        server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    // ── 요청 모양 ──

    @Test
    void openRouterSendsTheLineVoiceAndModelAsJsonWithTheKeyAsBearer() {
        byte[] pcm = openRouterFree().synthesize("가지 마.", "3d31499f0e13438bbce8dcce7b7c4298", Duration.ofSeconds(5));
        assertThat(pcm).isEqualTo(PCM);
        assertThat(decoded).singleElement().isEqualTo(MP3);
        Received request = received.getFirst();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/api/v1/audio/speech");
        assertThat(header(request, "Authorization")).isEqualTo("Bearer " + KEY);
        assertThat(header(request, "Content-type")).isEqualTo("application/json");
        assertThat(fields(request.body())).isEqualTo(Map.of("model", "fish-audio/s3-pro:free", "input", "가지 마.",
                "voice", "3d31499f0e13438bbce8dcce7b7c4298", "response_format", "mp3"));
    }

    @Test
    void theTwoOpenRouterStagesDifferOnlyInNameModelAndPaid() {
        OpenRouterVoiceStage free = openRouterFree();
        OpenRouterVoiceStage paid = new OpenRouterVoiceStage(base, "openrouter_paid", "fish-audio/s3-pro", true, KEY, json, call());
        assertThat(List.of(free.name(), free.paid(), free.maxInFlight())).containsExactly("openrouter_free", false, 0);
        assertThat(List.of(paid.name(), paid.paid(), paid.maxInFlight())).containsExactly("openrouter_paid", true, 0);
        paid.synthesize("하나", "v", Duration.ofSeconds(5));
        assertThat(received.getFirst().body().path("model").asString()).isEqualTo("fish-audio/s3-pro");

        // 운영 조립이 쓰는 이름·모델·주소.
        var call = call();
        OpenRouterVoiceStage realFree = OpenRouterVoiceStage.free(KEY, json, call);
        OpenRouterVoiceStage realPaid = OpenRouterVoiceStage.paid(KEY, json, call);
        assertThat(List.of(realFree.name(), realFree.paid(), realPaid.name(), realPaid.paid()))
                .containsExactly("openrouter_free", false, "openrouter_paid", true);
        assertThat(OpenRouterVoiceStage.BASE).isEqualTo(URI.create("https://openrouter.ai"));
    }

    @Test
    void fishSendsTheLineAndReferenceIdWithTheFreeModelHeader() {
        FishVoiceStage fish = new FishVoiceStage(base, KEY, json, call());
        assertThat(List.of(fish.name(), fish.paid(), fish.maxInFlight())).containsExactly("fish_free", false, 5);
        assertThat(fish.synthesize("가지 마.", "3d31499f0e13438bbce8dcce7b7c4298", Duration.ofSeconds(5))).isEqualTo(PCM);
        Received request = received.getFirst();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/v1/tts");
        assertThat(header(request, "Authorization")).isEqualTo("Bearer " + KEY);
        assertThat(header(request, "Model")).isEqualTo("s3-pro-free");
        assertThat(fields(request.body())).isEqualTo(Map.of("text", "가지 마.", "reference_id", "3d31499f0e13438bbce8dcce7b7c4298",
                "format", "mp3"));
        assertThat(FishVoiceStage.BASE).isEqualTo(URI.create("https://api.fish.audio"));
    }

    // ── 응답 처리 ──

    @Test
    void aRateLimitCarriesTheResetTimeFromXRateLimitResetFirst() {
        long reset = Instant.parse("2026-12-16T03:01:00Z").toEpochMilli();
        reply = exchange -> send(exchange, 429, Map.of("X-RateLimit-Reset", String.valueOf(reset), "Retry-After", "5"), new byte[0]);
        assertFailure(429, Instant.ofEpochMilli(reset));
    }

    @Test
    void anXRateLimitResetInEpochSecondsIsReadAsSeconds() {
        Instant reset = Instant.parse("2026-12-17T00:00:00Z");
        reply = exchange -> send(exchange, 429, Map.of("X-RateLimit-Reset", String.valueOf(reset.getEpochSecond())), new byte[0]);
        assertFailure(429, reset);
    }

    @Test
    void aRateLimitWithOnlyRetryAfterResetsThatManySecondsFromNow() {
        reply = exchange -> send(exchange, 429, Map.of("Retry-After", "30"), new byte[0]);
        assertFailure(429, NOW.plusSeconds(30));
    }

    @Test
    void aRateLimitWithoutTimesOrWithUnreadableTimesHasNoResetTime() {
        reply = exchange -> send(exchange, 429, Map.of(), new byte[0]);
        assertFailure(429, null);
        reply = exchange -> send(exchange, 429, Map.of("Retry-After", "Wed, 16 Dec 2026 03:01:00 GMT"), new byte[0]);
        assertFailure(429, null);
    }

    @Test
    void otherStatusesArePassedOnWithoutResetTime() {
        for (int status : new int[] {400, 402, 500, 503}) {
            reply = exchange -> send(exchange, status, Map.of(), "{\"error\":\"x\"}".getBytes());
            assertFailure(status, null);
        }
        assertThat(decoded).as("실패 응답은 풀지 않는다").isEmpty();
    }

    @Test
    void aSlowResponseIsCutAtTheTimeoutAsStatusZero() {
        reply = exchange -> {
            try {
                Thread.sleep(3_000);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
            send(exchange, 200, Map.of(), MP3);
        };
        long started = System.nanoTime();
        assertFailure(0, null, Duration.ofMillis(300));
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void anEmptyBodyAnUndecodableBodyAndARefusedConnectionAreStatusZero() {
        reply = exchange -> send(exchange, 200, Map.of(), new byte[0]);
        assertFailure(0, null);

        reply = exchange -> send(exchange, 200, Map.of(), MP3);
        var broken = new OpenRouterVoiceStage(base, "openrouter_free", "m", false, KEY, json,
                new SpeechCall(HttpClient.newHttpClient(), clock(), mp3 -> { throw new IllegalStateException("ffmpeg exited with status 1"); }));
        assertThatThrownBy(() -> broken.synthesize("하나", "v", Duration.ofSeconds(5)))
                .isInstanceOfSatisfying(VoiceStage.Failure.class, failure -> assertThat(failure.status()).isZero());

        server.stop(0);
        assertFailure(0, null);
    }

    @Test
    void theKeyNeverAppearsInFailures() {
        reply = exchange -> send(exchange, 401, Map.of(), ("{\"error\":\"bad key " + KEY + "\"}").getBytes());
        assertThatThrownBy(() -> openRouterFree().synthesize("하나", "v", Duration.ofSeconds(5)))
                .isInstanceOfSatisfying(VoiceStage.Failure.class, failure -> {
                    for (Throwable t = failure; t != null; t = t.getCause()) assertThat(String.valueOf(t)).doesNotContain(KEY);
                    assertThat(failure.getMessage()).isEqualTo("openrouter_free failed with status 401");
                });
    }

    // ── 도우미 ──

    private OpenRouterVoiceStage openRouterFree() {
        return new OpenRouterVoiceStage(base, "openrouter_free", "fish-audio/s3-pro:free", false, KEY, json, call());
    }

    private SpeechCall call() {
        Function<byte[], byte[]> decode = mp3 -> {
            decoded.add(mp3);
            return PCM;
        };
        return new SpeechCall(HttpClient.newHttpClient(), clock(), decode);
    }

    private static Clock clock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    private void assertFailure(int status, Instant resetAt) {
        assertFailure(status, resetAt, Duration.ofSeconds(5));
    }

    private void assertFailure(int status, Instant resetAt, Duration timeout) {
        for (VoiceStage stage : List.of(openRouterFree(), new FishVoiceStage(base, KEY, json, call()))) {
            assertThatThrownBy(() -> stage.synthesize("하나", "v", timeout)).as(stage.name())
                    .isInstanceOfSatisfying(VoiceStage.Failure.class, failure -> {
                        assertThat(failure.status()).as(stage.name()).isEqualTo(status);
                        assertThat(failure.resetAt()).as(stage.name()).isEqualTo(resetAt);
                    });
        }
    }

    private static String header(Received request, String name) {
        return request.headers().entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .flatMap(entry -> entry.getValue().stream()).findFirst().orElse(null);
    }

    private static Map<String, String> fields(JsonNode body) {
        Map<String, String> fields = new java.util.TreeMap<>();
        body.properties().forEach(entry -> fields.put(entry.getKey(), entry.getValue().asString()));
        return fields;
    }

    private static void send(HttpExchange exchange, int status, Map<String, String> headers, byte[] body) throws IOException {
        headers.forEach((name, value) -> exchange.getResponseHeaders().set(name, value));
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) exchange.getResponseBody().write(body);
        exchange.close();
    }
}
