package com.acttub.actingapi.reading.reading.adapter.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.app.ActiChatService;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** 액티한테 질문하기의 요청·응답 (SOMA-1423). 요청은 unknown key 를 거부한다. */
final class ActiChatDtos {
    private ActiChatDtos() {
    }

    /**
     * @param text 앞뒤 공백을 뺀 1~1000자. 어긋나면 422 acti_chat_invalid_message
     * @param scriptId 붙인 「내 대본」. 없는 것·남의 것은 404 script_not_found
     * @param replyToLineId 답장으로 붙인 그 대본의 줄. script_id 없이 오거나 그 대본의 줄이 아니면 422 acti_chat_invalid_message
     */
    @Schema(name = "ActiChatSendRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record SendRequest(
            @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID requestId,
            @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "앞뒤 공백을 뺀 1~1000자") String text,
            @Schema(nullable = true) UUID scriptId,
            @Schema(nullable = true) UUID replyToLineId) {
    }

    /** 답 말풍선 안 「인용」 중 붙인 대본에서 찾은 것. */
    @Schema(name = "ActiChatQuote", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record QuoteResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "인용이 든 말풍선(0부터)") int bubble,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "「」 안 글") String text,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "그 글이 든 대본 줄") UUID lineId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "대본 안 줄 순서(0부터)") int lineIndex) {
    }

    @Schema(name = "ActiChatMessage", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record MessageResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"actor", "acti"}) String role,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "질문은 보낸 글, 답은 말풍선을 빈 줄로 이은 글") String text,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "답은 말풍선 1~3개, 질문은 보낸 글 하나") List<String> bubbles,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "답 아래 누를 보기 0~3개. 질문은 비어 있다") List<String> choices,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<QuoteResponse> quotes,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID scriptId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                    description = "붙인 대본의 제목. 대본이 없거나 지워졌으면 null") String scriptTitle,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID replyToLineId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID requestId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt) {

        static MessageResponse of(ActiChatService.Message message) {
            return new MessageResponse(message.id(), message.role(), message.text(), message.bubbles(), message.choices(),
                    message.quotes().stream()
                            .map(quote -> new QuoteResponse(quote.bubble(), quote.text(), quote.lineId(), quote.lineIndex()))
                            .toList(),
                    message.scriptId(), message.scriptTitle(), message.replyToLineId(), message.requestId(), message.createdAt());
        }
    }

    @Schema(name = "ActiChatSent", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record SentResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) MessageResponse question,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) MessageResponse answer,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "방금 보낸 질문까지 센 뒤 오늘(한국 시간 자정부터) 더 물을 수 있는 수") int dailyLeft,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "무료 한도가 걸리는 회원인가. false 면 daily_left 는 Pro 등의 한도로 센 값이다") boolean freeLimited) {

        static SentResponse of(ActiChatService.Sent sent) {
            return new SentResponse(MessageResponse.of(sent.question()), MessageResponse.of(sent.answer()), sent.dailyLeft(),
                    sent.freeLimited());
        }
    }

    @Schema(name = "ActiChatHistory", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record HistoryResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "오래된 순") List<MessageResponse> messages,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "더 앞의 메시지가 있는가") boolean hasMore,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "오늘(한국 시간 자정부터) 더 물을 수 있는 수") int dailyLeft,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean freeLimited) {

        static HistoryResponse of(ActiChatService.Page page) {
            return new HistoryResponse(page.messages().stream().map(MessageResponse::of).toList(), page.hasMore(),
                    page.dailyLeft(), page.freeLimited());
        }
    }
}
