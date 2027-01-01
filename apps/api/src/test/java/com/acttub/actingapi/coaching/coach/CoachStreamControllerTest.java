package com.acttub.actingapi.coaching.coach;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.schema.UserStatus;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.platform.web.ApiErrorAdvice;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.support.WireJson;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.acttub.actingapi.platform.json.LenientJson;

class CoachStreamControllerTest {
    private final ConversationService service = mock(ConversationService.class);
    private final AccessGate auth = mock(AccessGate.class);
    private final FailureReporter failures = mock(FailureReporter.class);
    private final CoachStreamController controller = new CoachStreamController(service, auth, WireJson.MAPPER, failures);
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final UUID user = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();
    private final UUID requestId = UUID.randomUUID();

    private ConversationDtos.CoachReplyRequest body() {
        return new ConversationDtos.CoachReplyRequest(conversation, requestId, "붙잡고 싶었어요", 3L);
    }

    private String sent() throws Exception {
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    @Test void sendsDeltasThenTheSavedTurn() throws Exception {
        when(auth.gatedUser(request)).thenReturn(new AuthenticatedUser(user, "a@b.c", UserStatus.ACTIVE, false));
        when(service.reply(eq(user), eq(conversation), eq(requestId), eq("붙잡고 싶었어요"), eq(3L), any())).thenAnswer(call -> {
            CoachStream stream = call.getArgument(5);
            stream.begin();
            stream.delta("그때 ");
            stream.delta("속으로는\n어땠어요?");
            return new ConversationService.Turn(conversation, "open", null, 4, "그때 속으로는\n어땠어요?", 2, 24, List.of(), null);
        });
        controller.replyToCoachStream(body(), request, response);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).startsWith("text/event-stream");
        assertThat(response.getHeader("Cache-Control")).contains("no-transform");
        String text = sent();
        assertThat(text).contains("event: delta\ndata: {\"text\":\"그때 \"}\n\n",
                "event: delta\ndata: {\"text\":\"속으로는\\n어땠어요?\"}\n\n");
        int done = text.indexOf("event: done\ndata: ");
        assertThat(done).isGreaterThan(text.indexOf("event: delta"));
        String doneJson = text.substring(done + "event: done\ndata: ".length()).strip();
        assertThat(LenientJson.asText(WireJson.MAPPER.readTree(doneJson).path("message"))).isEqualTo("그때 속으로는\n어땠어요?");
    }

    @Test void rejectionsBeforeTheModelCallStayOrdinaryHttpErrors() {
        when(auth.gatedUser(request)).thenReturn(new AuthenticatedUser(user, "a@b.c", UserStatus.ACTIVE, false));
        when(service.reply(any(), any(), any(), any(), any(), any())).thenThrow(new ApiException(409, "conversation_conflict"));
        assertThatThrownBy(() -> controller.replyToCoachStream(body(), request, response))
                .isInstanceOf(ApiException.class).hasMessage("conversation_conflict");
        assertThat(response.isCommitted()).isFalse();
    }

    @Test void rejectionsReachAStreamOnlyClientAsTheJsonError() throws Exception {
        // 앱·웹은 Accept: text/event-stream 만 보낸다. 409 본문(JSON)이 협상에 막히면 처리 못 한 예외로 500·Sentry 가 된다.
        when(auth.gatedUser(any())).thenReturn(new AuthenticatedUser(user, "a@b.c", UserStatus.ACTIVE, false));
        when(service.reply(any(), any(), any(), any(), any(), any())).thenThrow(new ApiException(409, "conversation_conflict"));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new JacksonJsonHttpMessageConverter(WireJson.MAPPER))
                .setControllerAdvice(new ApiErrorAdvice(WireJson.MAPPER, failures))
                .build();
        String json = WireJson.MAPPER.writeValueAsString(body());
        assertThat(json).contains("\"conversation_id\"", "\"request_id\"");

        MvcResult result = mvc.perform(post("/v2/coach/reply/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content(json)).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(result.getResponse().getContentType()).startsWith("application/json");
        assertThat(result.getResponse().getContentAsString()).isEqualTo("{\"detail\":\"conversation_conflict\"}");
    }

    @Test void failuresAfterTheStreamOpenedArriveAsAnErrorEvent() throws Exception {
        when(auth.gatedUser(request)).thenReturn(new AuthenticatedUser(user, "a@b.c", UserStatus.ACTIVE, false));
        when(service.reply(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            ((CoachStream) call.getArgument(5)).begin();
            throw ApiException.external(502, "coach_response_unavailable", new IllegalStateException("empty"));
        });
        controller.replyToCoachStream(body(), request, response);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(sent()).contains("event: error\ndata: {\"status\":502,\"detail\":\"coach_response_unavailable\"}\n\n")
                .doesNotContain("event: done");
        verify(failures).report(any(IllegalStateException.class), any(), any());
    }
}
