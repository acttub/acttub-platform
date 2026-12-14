package com.acttub.actingapi.notification.push.adapter.expo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.acttub.actingapi.notification.push.app.PushMessage;
import com.acttub.actingapi.notification.push.app.SentPushTickets;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** Expo 가 받아 간 ticket 만 그 토큰과 함께 남기고, 남기기가 실패해도 발송 결과는 그대로다(SOMA-1238). */
class ExpoPushSenderRecordTest {

    private static final String URL = "https://exp.host/--/api/v2/push/send";

    private static final List<PushMessage> THREE = List.of(
            new PushMessage("ExponentPushToken[a]", "t", "b", Map.of()),
            new PushMessage("ExponentPushToken[b]", "t", "b", Map.of()),
            new PushMessage("ExponentPushToken[c]", "t", "b", Map.of()));

    private static final String TICKETS = """
            {"data":[
              {"status":"ok","id":"ticket-a"},
              {"status":"error","message":"gone","details":{"error":"DeviceNotRegistered"}},
              {"status":"ok"}
            ]}
            """;

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> ok(String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(body);
        return response;
    }

    @Test
    void recordsOnlyAcceptedTicketsWithTheirToken() {
        List<List<SentPushTickets.Ticket>> recorded = new ArrayList<>();
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        ExpoPushSender sender = new ExpoPushSender(new ObjectMapper(), URL, reporter, request -> ok(TICKETS), recorded::add);

        assertThat(sender.send(THREE)).containsExactly("ExponentPushToken[b]");
        assertThat(recorded).containsExactly(List.of(new SentPushTickets.Ticket("ticket-a", "ExponentPushToken[a]")));
        assertThat(reporter.reports()).isEmpty();
    }

    @Test
    void aFailedRecordIsReportedAndDoesNotChangeTheSendResult() {
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        ExpoPushSender sender = new ExpoPushSender(new ObjectMapper(), URL, reporter, request -> ok(TICKETS), tickets -> {
            throw new IllegalStateException("db down");
        });

        assertThat(sender.send(THREE)).containsExactly("ExponentPushToken[b]");
        assertThat(reporter.contexts()).containsExactly("ExpoPushSender.recordTickets");
    }
}
