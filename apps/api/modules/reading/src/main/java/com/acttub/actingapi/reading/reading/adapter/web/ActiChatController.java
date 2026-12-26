package com.acttub.actingapi.reading.reading.adapter.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.web.ApiValidationException;
import com.acttub.actingapi.reading.reading.adapter.web.ActiChatDtos.HistoryResponse;
import com.acttub.actingapi.reading.reading.adapter.web.ActiChatDtos.SendRequest;
import com.acttub.actingapi.reading.reading.adapter.web.ActiChatDtos.SentResponse;
import com.acttub.actingapi.reading.reading.app.ActiChatService;
import com.acttub.actingapi.reading.reading.domain.ActiChatRules;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 액티한테 질문하기 (SOMA-1423). 배우가 연기에 관해 뭐든 묻는 채팅 하나 — 회차에 묶이지 않고 회원마다 하나다. 회원 전용이다 — 경로가
 * {@code /v2/reading/**} 밖이다.
 */
@RestController
@RequestMapping("/v2/acti-chat")
@Access(AccessLevel.PROTECTED)
class ActiChatController {
    private static final String TAG = "v2-acti-chat";

    private final ActiChatService chat;
    private final AccessGate auth;

    ActiChatController(ActiChatService chat, AccessGate auth) {
        this.chat = chat;
        this.auth = auth;
    }

    @Operation(
            summary = "List Acti Chat Messages",
            description = """
                    채팅 기록, 오래된 순. before 는 지금 보이는 가장 오래된 메시지 id 이고 그보다 앞의 것을 준다(limit 1~50, 기본 30).
                    답을 기다리는 질문은 싣지 않는다. 없는 id·남의 id 는 422 acti_chat_invalid_cursor.""",
            operationId = "list_acti_chat_messages_v2_acti_chat_messages_get",
            tags = TAG,
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponse(responseCode = "200", description = "Successful Response",
            content = @Content(schema = @Schema(implementation = HistoryResponse.class)))
    @GetMapping("/messages")
    HistoryResponse history(
            @Parameter(schema = @Schema(nullable = true)) @RequestParam(required = false) UUID before,
            // type 을 적지 않으면 @Schema 가 파라미터 타입을 덮어써 string 으로 문서화된다(게시판과 같은 선언).
            @Parameter(schema = @Schema(type = "integer", nullable = true, minimum = "1", maximum = "50",
                    exclusiveMinimum = false, exclusiveMaximum = false))
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        UUID userId = auth.gatedUser(request).id();
        validateLimit(limit);
        return HistoryResponse.of(chat.history(userId, before, limit == null ? ActiChatRules.PAGE : limit));
    }

    @Operation(
            summary = "Send Acti Chat Message",
            description = """
                    질문을 보내고 액티의 답(말풍선 1~3개·보기·대본 인용)을 받는다. 새로 답하면 201, 같은 request_id 로 다시 오면 먼저 받은 답을
                    200 으로 준다. 같은 request_id 가 아직 답을 기다리는 중이면 409 acti_chat_in_progress. script_id 를 주면 그 대본 원문을
                    근거로 답한다(없는 것·남의 것 404 script_not_found). 글이 비었거나 1000자를 넘거나 reply_to_line_id 가 그 대본의 줄이
                    아니면 422 acti_chat_invalid_message. 하루(한국 시간 자정부터) 한도를 넘으면 무료 한도가 걸리는 회원은 10개 초과 429
                    free_acti_chat_daily_limit, 그 밖은 100개 초과 429 acti_chat_daily_limit. 모델이 실패하면 502 acti_chat_failed(질문을
                    남기지 않아 같은 request_id 로 다시 보낼 수 있다).""",
            operationId = "send_acti_chat_message_v2_acti_chat_messages_post",
            tags = TAG,
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponse(responseCode = "201", description = "답했다",
            content = @Content(schema = @Schema(implementation = SentResponse.class)))
    @ApiResponse(responseCode = "200", description = "같은 request_id 의 재전송",
            content = @Content(schema = @Schema(implementation = SentResponse.class)))
    @ApiResponse(responseCode = "422", description = "Validation Error",
            content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    @PostMapping("/messages")
    ResponseEntity<SentResponse> send(@Valid @RequestBody SendRequest body, HttpServletRequest request) {
        UUID userId = auth.gatedUser(request).id();
        ActiChatService.Sent sent = chat.send(userId, body.requestId(), body.text(), body.scriptId(), body.replyToLineId());
        return ResponseEntity.status(sent.created() ? 201 : 200).body(SentResponse.of(sent));
    }

    private static void validateLimit(Integer limit) {
        if (limit == null) {
            return;
        }
        if (limit < 1) {
            throw validationError("greater_than_equal", "Input should be greater than or equal to 1", limit, Map.of("ge", 1));
        }
        if (limit > ActiChatRules.PAGE_MAX) {
            throw validationError("less_than_equal", "Input should be less than or equal to 50", limit,
                    Map.of("le", ActiChatRules.PAGE_MAX));
        }
    }

    private static ApiValidationException validationError(
            String type, String message, Object input, Map<String, Object> context) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("type", type);
        error.put("loc", List.of("query", "limit"));
        error.put("msg", message);
        error.put("input", input);
        error.put("ctx", context);
        return new ApiValidationException(List.of(error));
    }
}
