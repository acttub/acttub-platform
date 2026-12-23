package com.acttub.actingapi.warmup;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.platform.http.RestClients;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.security.PendingConsentGate;
import com.acttub.actingapi.platform.security.ProfileGate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 트래픽을 받기 전에 모든 요청이 지나는 길을 미리 지나 그 클래스를 불러온다(SOMA-1312).
 *
 * <p>가상 스레드는 클래스를 불러오다 jar 락에 막히면 캐리어(가상 스레드를 실제로 돌리는 스레드)를 놓지 못한다. 배포 직후 첫
 * 요청들이 몰려 캐리어 둘이 모두 그렇게 묶이자 API 전체가 멈췄다. 그래서 <b>요청을 하나씩만 보낸다</b> — 동시에 보내면 웜업이 같은
 * 멈춤을 만든다.
 *
 * <p>Spring 은 이 러너가 끝난 뒤에 준비 완료로 바꾸고, 그때까지 {@code /health} 는 503 이다.
 */
@Component
class WarmupRunner implements ApplicationRunner {
    /** 기동 시간과 합쳐도 새 컨테이너를 기다리는 시간(compose 헬스체크 약 170초, deploy.sh 180초)보다 짧아야 한다. */
    private static final Duration LIMIT = Duration.ofSeconds(30);
    private static final int ROUNDS = 2;
    private static final Logger LOG = LoggerFactory.getLogger(WarmupRunner.class);

    private final Environment environment;
    private final JwtService tokens;
    private final PendingConsentGate consents;
    private final ProfileGate profiles;
    private final FailureReporter failures;
    private final Duration limit;

    @Autowired
    WarmupRunner(
            Environment environment,
            JwtService tokens,
            PendingConsentGate consents,
            ProfileGate profiles,
            FailureReporter failures) {
        this(environment, tokens, consents, profiles, failures, LIMIT);
    }

    WarmupRunner(
            Environment environment,
            JwtService tokens,
            PendingConsentGate consents,
            ProfileGate profiles,
            FailureReporter failures,
            Duration limit) {
        this.environment = environment;
        this.tokens = tokens;
        this.consents = consents;
        this.profiles = profiles;
        this.failures = failures;
        this.limit = limit;
    }

    @Override
    public void run(ApplicationArguments args) {
        Integer port = environment.getProperty("local.server.port", Integer.class);
        if (port == null) {
            // 서버를 띄우지 않은 기동(MockMvc 테스트)이다. 받을 요청이 없다.
            return;
        }
        long started = System.nanoTime();
        FutureTask<Void> warmup = new FutureTask<>(() -> warm("http://localhost:" + port), null);
        Thread.ofPlatform().daemon().name("warmup").start(warmup);
        try {
            warmup.get(limit.toMillis(), TimeUnit.MILLISECONDS);
            LOG.info("Warmup finished in {} ms", (System.nanoTime() - started) / 1_000_000);
        } catch (ExecutionException failed) {
            failures.report(failed.getCause(), new FailureContext("WarmupRunner.run"));
        } catch (TimeoutException late) {
            // TimeoutException 을 그대로 보고하면 바깥 서비스 장애로 분류된다(FailureClassifier).
            failures.report(new IllegalStateException("warmup did not finish within " + limit),
                    new FailureContext("WarmupRunner.run"));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            warmup.cancel(true);
        }
    }

    private void warm(String baseUrl) {
        RestClient http = RestClients.builder().baseUrl(baseUrl).build();
        UUID unregisteredUserId = UUID.randomUUID();
        String token = tokens.issueAccessToken(unregisteredUserId).value();
        for (int round = 0; round < ROUNDS; round++) {
            send(200, http.get().uri(WarmupController.PATH));
            send(200, http.post().uri(WarmupController.PATH).contentType(MediaType.APPLICATION_JSON)
                    .body(new WarmupController().read()));
            send(422, http.post().uri(WarmupController.PATH).contentType(MediaType.APPLICATION_JSON).body("{}"));
            send(401, http.get().uri(WarmupController.GATED_PATH));
            // 서명이 맞아야 토큰 해석과 회원 조회까지 간다.
            send(401, http.get().uri(WarmupController.PATH).headers(headers -> headers.setBearerAuth(token)));
            // 401 로 끝난 요청은 게이트의 동의·프로필 조회까지 가지 못한다. 읽기만 한다.
            consents.undecidedFor(unregisteredUserId);
            profiles.completeFor(unregisteredUserId);
        }
    }

    private static void send(int expected, RestClient.RequestHeadersSpec<?> request) {
        request.exchange((sent, response) -> {
            response.getBody().readAllBytes();
            int status = response.getStatusCode().value();
            if (status != expected) {
                throw new IllegalStateException("warmup expected " + expected + " but got " + status + ": "
                        + sent.getMethod() + " " + sent.getURI().getPath());
            }
            return null;
        });
    }
}
