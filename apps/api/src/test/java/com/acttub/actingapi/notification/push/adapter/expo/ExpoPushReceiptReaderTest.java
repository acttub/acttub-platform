package com.acttub.actingapi.notification.push.adapter.expo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Flow;

import com.acttub.actingapi.notification.push.app.PushReceiptReader.Outcome;
import com.acttub.actingapi.notification.push.app.PushReceiptReader.Receipt;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** getReceipts 의 답을 영수증으로 가르고, 실패는 빈 값으로 돌려준다(SOMA-1238). */
class ExpoPushReceiptReaderTest {

    private static final String URL = "https://exp.host/--/api/v2/push/getReceipts";

    private final RecordingFailureReporter reporter = new RecordingFailureReporter();

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> response(int status, String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        return response;
    }

    private ExpoPushReceiptReader reader(ExpoPushSender.RequestSender sender) {
        return new ExpoPushReceiptReader(new ObjectMapper(), URL, reporter, sender);
    }

    @Test
    void sortsReceiptsAndLeavesUnknownOrMissingOnesOut() {
        List<HttpRequest> requests = new ArrayList<>();
        var read = reader(request -> {
            requests.add(request);
            return response(200, """
                    {"data":{
                      "a":{"status":"ok"},
                      "b":{"status":"error","message":"gone","details":{"error":"DeviceNotRegistered"}},
                      "c":{"status":"error","message":"slow down","details":{"error":"MessageRateExceeded"}},
                      "d":{"status":"error","message":"?"},
                      "e":{"status":"later"}
                    }}
                    """);
        }).read(List.of("a", "b", "c", "d", "e", "f"));

        assertThat(read).hasValue(Map.of(
                "a", Receipt.DELIVERED,
                "b", new Receipt(Outcome.DEVICE_NOT_REGISTERED, "DeviceNotRegistered"),
                "c", new Receipt(Outcome.FAILED, "MessageRateExceeded"),
                "d", new Receipt(Outcome.FAILED, "unknown")));
        assertThat(reporter.reports()).isEmpty();
        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.uri().toString()).isEqualTo(URL);
            assertThat(request.method()).isEqualTo("POST");
            assertThat(body(request)).isEqualTo("{\"ids\":[\"a\",\"b\",\"c\",\"d\",\"e\",\"f\"]}");
        });
    }

    @Test
    void httpErrorsAndUnreadableAnswersAreReportedAndEmpty() {
        assertThat(reader(request -> response(500, "{}")).read(List.of("a"))).isEmpty();
        assertThat(reader(request -> response(200, "not json")).read(List.of("a"))).isEmpty();
        assertThat(reader(request -> response(200, "{\"data\":[]}")).read(List.of("a"))).isEmpty();

        assertThat(reporter.reports()).hasSize(3).allSatisfy(report -> {
            assertThat(report.context()).isEqualTo("ExpoPushReceiptReader.read");
            assertThat(report.kind()).isEqualTo(FailureKind.EXTERNAL);
        });
        assertThat(reporter.reports().getFirst().failure().getMessage())
                .isEqualTo("expo push receipts rejected with HTTP 500");
    }

    @Test
    void unreachableExpoIsEmptyWithoutAReport() {
        assertThat(reader(request -> {
            throw new IOException("connection refused");
        }).read(List.of("a"))).isEmpty();
        assertThat(reporter.reports()).isEmpty();
    }

    private static String body(HttpRequest request) {
        StringBuilder text = new StringBuilder();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer item) {
                text.append(StandardCharsets.UTF_8.decode(item));
            }

            @Override
            public void onError(Throwable throwable) {
            }

            @Override
            public void onComplete() {
            }
        });
        return text.toString();
    }
}
