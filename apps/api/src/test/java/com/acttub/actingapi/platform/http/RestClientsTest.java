package com.acttub.actingapi.platform.http;

import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.type;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.nameMatching;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;
import com.sun.net.httpserver.HttpServer;
import com.acttub.actingapi.support.ProductionClasses;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * 바깥 API 를 부르는 {@link RestClient} 가 JSON 을 옮기기 전(Boot 3.5·Jackson 2)과 같게 읽고 쓰는지 실제 HTTP 로 본다.
 *
 * <p>아래 기대값은 Boot 3.5.16 의 {@code RestClient.builder()} 가 낸 그대로다. Spring 기본 변환기(Jackson 3 기본값)가
 * 쓰이면 레코드 속성이 알파벳 순으로 나간다.
 */
class RestClientsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 결제·알림 본문처럼 이름 규칙 주석을 쓰는 모양. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Order(String orderId, String posterUrl) {
    }

    /** 선언 순서가 알파벳 순서와 다르다. */
    record Unsorted(String zeta, int alpha) {
    }

    private HttpServer server;
    private final AtomicReference<String> received = new AtomicReference<>();
    private volatile String reply = "{}";

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = reply.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    /**
     * 홈서버 Langfuse 는 평문 주소였다. HTTP/2 로 올리자는 헤더를 받으면 서버가 답 없이 끊어 기록이 모두 버려졌다(dev 실측, 2026-09-13).
     */
    @Test
    void timedClientsStayOnHttp11AndDoNotFollowRedirects() {
        AtomicReference<String> upgrade = new AtomicReference<>();
        AtomicReference<String> followed = new AtomicReference<>();
        server.createContext("/moved", exchange -> {
            upgrade.set(exchange.getProtocol() + " " + exchange.getRequestHeaders().getFirst("Upgrade"));
            exchange.getResponseHeaders().set("Location", "/elsewhere");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/elsewhere", exchange -> {
            followed.set(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });

        int status = RestClients.builder(Duration.ofSeconds(5), Duration.ofSeconds(5)).build().get()
                .uri("http://127.0.0.1:" + server.getAddress().getPort() + "/moved")
                .exchange((request, response) -> response.getStatusCode().value());

        assertThat(status).isEqualTo(302);
        assertThat(upgrade.get()).isEqualTo("HTTP/1.1 null");
        assertThat(followed.get()).isNull();
    }

    @Test
    void timedClientsGiveUpOnAServerThatDoesNotAnswer() {
        CountDownLatch finish = new CountDownLatch(1);
        server.createContext("/slow", exchange -> {
            try {
                finish.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        try {
            assertThatThrownBy(() -> RestClients.builder(Duration.ofSeconds(5), Duration.ofMillis(200)).build().get()
                    .uri("http://127.0.0.1:" + server.getAddress().getPort() + "/slow").retrieve().toBodilessEntity())
                    .isInstanceOf(ResourceAccessException.class);
        } finally {
            finish.countDown();
        }
    }

    private RestClient client() {
        return RestClients.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).build();
    }

    private String send(Object body) {
        client().post().uri("/").contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity();
        return received.get();
    }

    @Test
    void treeGoesOutAsTheJsonItHolds() throws Exception {
        // OpenAI 요청(RestClientOpenAiTransport)이 이 모양이다.
        assertThat(send(JSON.readTree("{\"model\":\"m\",\"input\":\"안녕\"}"))).isEqualTo("{\"model\":\"m\",\"input\":\"안녕\"}");
    }

    @Test
    void namingAnnotationNamesTheOutgoingFields() {
        assertThat(send(new Order("o-1", null))).isEqualTo("{\"order_id\":\"o-1\",\"poster_url\":null}");
    }

    @Test
    void recordFieldsGoOutInDeclarationOrder() {
        assertThat(send(new Unsorted("z", 1))).isEqualTo("{\"zeta\":\"z\",\"alpha\":1}");
    }

    @Test
    void plainMapGoesOutAsIs() {
        // Slack 알림(SupportSlackChannel)이 이 모양이다.
        assertThat(send(Map.of("text", "문의 <1>"))).isEqualTo("{\"text\":\"문의 <1>\"}");
    }

    @Test
    void responsesAreReadAsBefore() {
        reply = "{\"order_id\":\"o-2\",\"poster_url\":\"https://x/p.jpg\"}";

        assertThat(client().get().uri("/").retrieve().body(Order.class)).isEqualTo(new Order("o-2", "https://x/p.jpg"));
        assertThat(LenientJson.asText(client().get().uri("/").retrieve().body(JsonNode.class).path("order_id"))).isEqualTo("o-2");
    }

    @Test
    void mainCodeBuildsRestClientsOnlyHere() {
        noClasses().that().doNotHaveFullyQualifiedName(RestClients.class.getName())
                .should().callMethodWhere(target(owner(type(RestClient.class))).and(target(nameMatching("builder|create"))))
                .because("RestClient.builder()·create() 는 Jackson 3 기본값으로 JSON 을 써서 다른 JSON 경로와 규칙이 갈린다")
                .check(ProductionClasses.get());
    }
}
