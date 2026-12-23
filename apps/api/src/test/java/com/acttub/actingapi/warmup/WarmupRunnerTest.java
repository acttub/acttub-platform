package com.acttub.actingapi.warmup;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.security.PendingConsentGate;
import com.acttub.actingapi.platform.security.ProfileGate;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ApplicationAvailabilityBean;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.Environment;
import tools.jackson.databind.json.JsonMapper;

/** 가짜 서버로 웜업의 순서와 실패를 본다. 실제 서버를 지나는 것은 {@code HealthAndBootIT} 가 본다. */
class WarmupRunnerTest {

    private final List<String> steps = new CopyOnWriteArrayList<>();
    private final AtomicInteger running = new AtomicInteger();
    private final AtomicInteger mostAtOnce = new AtomicInteger();
    private final List<Throwable> reported = new CopyOnWriteArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private HttpServer server;
    private volatile boolean broken;
    private volatile boolean stuck;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("localhost"), 0), 0);
        // 요청마다 스레드를 줘, 겹쳐 보내면 겹쳐 세어지게 한다.
        server.setExecutor(workers);
        server.createContext("/", this::answer);
        server.start();
    }

    @AfterEach
    void stop() {
        release.countDown();
        server.stop(0);
        workers.shutdownNow();
    }

    @Test
    void stepsRunOneAtATimeAndCoverEveryAnswerShapeAndTheGateLookups() {
        boot(Duration.ofSeconds(20)).close();

        List<String> round = List.of(
                "GET /internal/warmup",
                "POST /internal/warmup",
                "POST /internal/warmup",
                "GET /internal/warmup/gated",
                "GET /internal/warmup with token",
                "consents",
                "profile");
        assertThat(reported).isEmpty();
        assertThat(steps).containsExactlyElementsOf(Stream.of(round, round).flatMap(List::stream).toList());
        assertThat(mostAtOnce).hasValue(1);
    }

    @Test
    void aFailedWarmupIsReportedOnceAndTheServerStillBecomesReady() {
        broken = true;
        try (ConfigurableApplicationContext context = boot(Duration.ofSeconds(20))) {
            assertThat(readiness(context)).isEqualTo(ReadinessState.ACCEPTING_TRAFFIC);
        }
        assertThat(reported).singleElement().isInstanceOf(IllegalStateException.class)
                .extracting(Throwable::getMessage).asString().contains("expected 200 but got 500", "GET /internal/warmup");
    }

    @Test
    void aStuckWarmupIsAbandonedAtTheLimitAndTheServerStillBecomesReady() {
        stuck = true;
        try (ConfigurableApplicationContext context = boot(Duration.ofMillis(300))) {
            assertThat(readiness(context)).isEqualTo(ReadinessState.ACCEPTING_TRAFFIC);
            assertThat(release.getCount()).as("첫 요청이 아직 답을 못 받은 채로 준비 완료가 됐다").isOne();
        }
        assertThat(reported).singleElement().isInstanceOf(IllegalStateException.class)
                .extracting(Throwable::getMessage).isEqualTo("warmup did not finish within PT0.3S");
        assertThat(steps).as("시한 뒤에는 다음 단계로 가지 않는다").containsExactly("GET /internal/warmup");
    }

    private static ReadinessState readiness(ConfigurableApplicationContext context) {
        return context.getBean(ApplicationAvailability.class).getReadinessState();
    }

    /** 가짜 서버를 상대로 실제 기동 순서(러너가 끝난 뒤 준비 완료)를 지난다. */
    private ConfigurableApplicationContext boot(Duration limit) {
        return new SpringApplicationBuilder(ApplicationAvailabilityBean.class)
                .web(WebApplicationType.NONE)
                .properties("local.server.port=" + server.getAddress().getPort(), "acttub.dotenv.enabled=false")
                .initializers(context -> ((GenericApplicationContext) context)
                        .registerBean(WarmupRunner.class, () -> runner(context.getEnvironment(), limit)))
                .run();
    }

    private WarmupRunner runner(Environment environment, Duration limit) {
        PendingConsentGate consents = new PendingConsentGate() {
            @Override
            public List<Document> undecidedFor(UUID userId) {
                step("consents");
                return List.of();
            }

            @Override
            public List<Document> undecidedAmong(UUID userId, boolean guest, Set<String> documentTypes) {
                return List.of();
            }
        };
        ProfileGate profiles = userId -> {
            step("profile");
            return false;
        };
        FailureReporter failures = new FailureReporter() {
            @Override
            public void report(Throwable failure, FailureKind kind, FailureContext context) {
                reported.add(failure);
            }
        };
        JwtService tokens = new JwtService("test-secret", Clock.systemUTC(), JsonMapper.builder().build());
        return new WarmupRunner(environment, tokens, consents, profiles, failures, limit);
    }

    private void answer(HttpExchange exchange) throws IOException {
        boolean token = exchange.getRequestHeaders().containsKey("Authorization");
        String path = exchange.getRequestURI().getPath();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        step(exchange.getRequestMethod() + " " + path + (token ? " with token" : ""));
        int status = broken ? 500 : token || path.endsWith("/gated") ? 401 : body.equals("{}") ? 422 : 200;
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }

    /** 잠깐 머물러, 다음 단계가 기다리지 않고 오면 함께 세어지게 한다. */
    private void step(String name) {
        steps.add(name);
        mostAtOnce.accumulateAndGet(running.incrementAndGet(), Math::max);
        try {
            if (stuck) {
                release.await(20, TimeUnit.SECONDS);
            } else {
                Thread.sleep(20);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            running.decrementAndGet();
        }
    }
}
