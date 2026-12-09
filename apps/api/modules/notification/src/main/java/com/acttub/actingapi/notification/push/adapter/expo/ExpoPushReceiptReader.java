package com.acttub.actingapi.notification.push.adapter.expo;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.acttub.actingapi.notification.push.app.PushReceiptReader;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.observability.FailureReporter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Expo Push API 의 getReceipts 로 영수증을 읽는다(SOMA-1238). 답은 {@code {"data":{"<ticket id>":{"status":"ok"}}}} 꼴이고,
 * 아직 영수증이 나오지 않은 id 는 답에 없다.
 *
 * <p>다시 시도하지 않는다 — 실패하면 ticket 이 남아 다음 회차가 다시 읽는다. 연결 실패 같은 일시 오류는 경고 로그만 남기고,
 * HTTP 오류와 읽지 못한 답은 바깥 의존의 실패라 보고한다(ADR-025). 보고에는 ticket id 도 싣지 않는다.
 */
@Component
class ExpoPushReceiptReader implements PushReceiptReader {

    private static final Logger LOGGER = Logger.getLogger(ExpoPushReceiptReader.class.getName());
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String CONTEXT = "ExpoPushReceiptReader.read";

    private final ObjectMapper json;
    private final URI endpoint;
    private final FailureReporter failureReporter;
    private final ExpoPushSender.RequestSender sender;

    @Autowired
    ExpoPushReceiptReader(
            ObjectMapper json,
            @Value("${EXPO_PUSH_RECEIPTS_URL:https://exp.host/--/api/v2/push/getReceipts}") String endpoint,
            FailureReporter failureReporter) {
        this(json, endpoint, failureReporter, defaultSender());
    }

    ExpoPushReceiptReader(
            ObjectMapper json, String endpoint, FailureReporter failureReporter, ExpoPushSender.RequestSender sender) {
        this.json = json;
        this.endpoint = URI.create(endpoint);
        this.failureReporter = failureReporter;
        this.sender = sender;
    }

    @Override
    public Optional<Map<String, Receipt>> read(List<String> ticketIds) {
        try {
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("ids", ticketIds))))
                    .build();
            HttpResponse<String> response = sender.send(request);
            if (response.statusCode() / 100 != 2) {
                report("expo push receipts rejected with HTTP " + response.statusCode());
                return Optional.empty();
            }
            return receipts(response.body());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            LOGGER.warning("expo push receipts interrupted");
        } catch (java.io.IOException | JacksonException exception) {
            LOGGER.log(Level.WARNING, "expo push receipts unreachable", exception);
        } catch (Exception exception) {
            LOGGER.log(Level.WARNING, "expo push receipts failed", exception);
            failureReporter.report(exception, FailureKind.EXTERNAL, new FailureContext(CONTEXT));
        }
        return Optional.empty();
    }

    /** 모르는 {@code status} 는 아직 나오지 않은 영수증으로 본다. */
    private Optional<Map<String, Receipt>> receipts(String body) {
        JsonNode data;
        try {
            data = json.readTree(body).path("data");
        } catch (Exception unreadable) {
            data = null;
        }
        if (data == null || !data.isObject()) {
            report("expo push receipts are unreadable");
            return Optional.empty();
        }
        Map<String, Receipt> receipts = new HashMap<>();
        for (Map.Entry<String, JsonNode> entry : data.properties()) {
            JsonNode receipt = entry.getValue();
            String status = LenientJson.asText(receipt.path("status"));
            if ("ok".equals(status)) {
                receipts.put(entry.getKey(), Receipt.DELIVERED);
            } else if ("error".equals(status)) {
                String error = LenientJson.asText(receipt.path("details").path("error"), "unknown");
                receipts.put(entry.getKey(), "DeviceNotRegistered".equals(error)
                        ? new Receipt(Outcome.DEVICE_NOT_REGISTERED, error)
                        : new Receipt(Outcome.FAILED, error));
            }
        }
        return Optional.of(receipts);
    }

    private void report(String what) {
        LOGGER.warning(what);
        failureReporter.report(new IllegalStateException(what), FailureKind.EXTERNAL, new FailureContext(CONTEXT));
    }

    private static ExpoPushSender.RequestSender defaultSender() {
        HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
        return request -> http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
