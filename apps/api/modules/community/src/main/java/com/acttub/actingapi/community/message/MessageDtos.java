package com.acttub.actingapi.community.message;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

final class MessageDtos {
    private MessageDtos() {
    }

    record StartDirectConversationRequest(
            @NotNull @Schema(description = "대화 상대(게시판 글·댓글의 작성자)") UUID userId,
            @Schema(nullable = true, description = "대화를 연 게시판 글. 새 대화일 때만 남고 대화방 머리에 제목 한 줄로 보인다")
            UUID postId) {
    }

    record SendDirectMessageRequest(
            @NotNull UUID requestId,
            @NotNull @Schema(description = "앞뒤 공백을 걷고 1~1000자(코드 포인트). 글자만이다") String body) {
    }

    record ReadDirectConversationRequest(
            @Schema(nullable = true, description = "화면에 보인 마지막 메시지. 그 메시지까지만 읽은 것으로 둔다. 비우면 지금까지 온 것을 모두 읽은 것으로 둔다")
            UUID upToMessageId) {
    }

    record DirectConversationReportRequest(
            @NotNull @Schema(allowableValues = {
                    "copyright", "inappropriate", "spam", "duplicate", "other", "abuse", "sexual", "privacy"})
            String reason,
            @Schema(nullable = true, maxLength = 500) String detail) {
    }

    record DirectConversationPartner(UUID id,
            @Schema(description = "공개 이름(게시판과 같다, 없으면 \"배우\"). 탈퇴했으면 \"탈퇴한 사용자\"") String name,
            @Schema(nullable = true, description = "프로필 사진을 볼 짧은 주소(1시간). 없거나 탈퇴했으면 null") String photoUrl,
            boolean withdrawn) {
        static DirectConversationPartner of(MessageService.Partner partner) {
            return new DirectConversationPartner(partner.id(), partner.name(), partner.photoUrl(), partner.withdrawn());
        }
    }

    record DirectConversationOriginPost(UUID id, String title) {
    }

    record DirectConversationPayload(UUID id, DirectConversationPartner partner,
            @Schema(nullable = true, description = "대화를 연 게시판 글. 없거나 지금 보이지 않으면(지움·가림·차단) null")
            DirectConversationOriginPost originPost,
            boolean canSend,
            @Schema(nullable = true,
                    allowableValues = {"partner_unavailable", "message_blocked"},
                    description = "보낼 수 없는 까닭. 상대가 탈퇴했으면 partner_unavailable, 어느 쪽이든 차단했으면 message_blocked")
            String unavailableReason,
            Instant createdAt, @Schema(nullable = true) Instant lastMessageAt) {
        static DirectConversationPayload of(MessageService.ConversationView view) {
            return new DirectConversationPayload(
                    view.id(),
                    DirectConversationPartner.of(view.partner()),
                    view.originPost() == null ? null : new DirectConversationOriginPost(view.originPost().id(), view.originPost().title()),
                    view.canSend(),
                    view.unavailableReason(),
                    view.createdAt(),
                    view.lastMessageAt());
        }
    }

    record DirectLastMessage(@Schema(description = "본문 앞 80자") String preview, boolean mine, Instant createdAt) {
    }

    record DirectConversationSummary(UUID id, DirectConversationPartner partner,
            @Schema(nullable = true) DirectLastMessage lastMessage,
            @Schema(description = "상대가 보냈고 내가 아직 읽지 않은 수") int unreadCount,
            @Schema(nullable = true) Instant lastMessageAt) {
        static DirectConversationSummary of(MessageService.SummaryView view) {
            return new DirectConversationSummary(
                    view.id(),
                    DirectConversationPartner.of(view.partner()),
                    view.lastMessage() == null ? null : new DirectLastMessage(
                            view.lastMessage().preview(), view.lastMessage().mine(), view.lastMessage().createdAt()),
                    Math.toIntExact(view.unreadCount()),
                    view.lastMessageAt());
        }
    }

    record DirectConversationListResponse(List<DirectConversationSummary> conversations,
            @Schema(nullable = true) String nextCursor) {
    }

    record DirectMessagePayload(UUID id, UUID conversationId, String body, boolean mine, Instant createdAt) {
        static DirectMessagePayload of(MessageService.MessageView view) {
            return new DirectMessagePayload(view.id(), view.conversationId(), view.body(), view.mine(), view.createdAt());
        }
    }

    record DirectMessageListResponse(@Schema(description = "최근 것부터") List<DirectMessagePayload> messages,
            @Schema(nullable = true, description = "더 옛 메시지를 읽을 커서") String nextCursor) {
    }

    record DirectUnreadCountResponse(int unreadCount) {
    }
}
