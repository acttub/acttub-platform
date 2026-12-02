package com.acttub.actingapi.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import com.acttub.actingapi.ActingApiApplication;
import com.acttub.actingapi.support.PostgresContainerSupport;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

class ExternalOperationPrometheusIT {
    @Test
    void startupExposesOnlyTheSnapshotGaugesOverTheManagementHttpEndpoint() throws Exception {
        String url = PostgresContainerSupport.deployStyleUrl(
                PostgresContainerSupport.createDatabaseName("operation_prometheus"));
        try (var app = new SpringApplicationBuilder(ActingApiApplication.class)
                .properties("DATABASE_URL=" + url, "JWT_SECRET=test-secret")
                .run("--server.port=0", "--management.server.port=0", "--MONITORING_TOKEN=operation-test",
                        "--ANALYSIS_WORKER_ENABLED=false", "--EXTERNAL_OPERATION_SNAPSHOT_MS=25")) {
            int port = app.getEnvironment().getRequiredProperty("local.management.port", Integer.class);
            try (HttpClient client = HttpClient.newHttpClient()) {
                var response = client.send(HttpRequest.newBuilder(
                                URI.create("http://localhost:" + port + "/actuator/prometheus"))
                        .header("Authorization", "Bearer operation-test").GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(200);
                String body = response.body();
                // 옛 큐 워커와 함께 카운터·histogram 은 지웠다(SOMA-1140). 상태 표본 게이지만 남는다.
                for (String metric : new String[] {"accepted", "attempts", "requeues", "terminal", "external_calls"}) {
                    assertThat(body).doesNotContain("acttub_external_operations_" + metric + "_total");
                }
                for (String timer : new String[] {"wait", "execution", "elapsed"}) {
                    assertThat(body).doesNotContain("acttub_external_operations_" + timer + "_seconds");
                }
                assertThat(body).contains("acttub_external_operations_current{", "acttub_external_operations_unmeasured{",
                        "acttub_external_operations_oldest_unfinished_age_seconds{");
                assertThat(body).doesNotContain("operation_id=", "session_id=", "user_id=", "lease_token=");
                java.util.concurrent.Callable<Double> snapshotTime = () -> {
                    var current = client.send(HttpRequest.newBuilder(
                                    URI.create("http://localhost:" + port + "/actuator/prometheus"))
                            .timeout(Duration.ofSeconds(2)).header("Authorization", "Bearer operation-test").GET().build(),
                            HttpResponse.BodyHandlers.ofString());
                    assertThat(current.statusCode()).isEqualTo(200);
                    String sample = current.body().lines().filter(line -> line.startsWith(
                            "acttub_external_operations_snapshot_timestamp_seconds{")).findFirst().orElseThrow();
                    return Double.parseDouble(sample.substring(sample.lastIndexOf(' ') + 1));
                };
                await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> assertThat(snapshotTime.call()).isPositive());
                double first = snapshotTime.call();
                // 표본은 수집 요청과 따로 자기 주기로 다시 읽힌다. 테스트는 주기를 운영 기본값(5초) 대신 25ms 로 두어 다음 갱신을 곧 본다.
                await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> assertThat(snapshotTime.call()).isGreaterThan(first));
            }
        }
    }
}
