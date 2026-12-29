package com.acttub.actingapi.community.community.adapter.web;

import java.math.BigInteger;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

final class CommunityDtos {
    private CommunityDtos() {
    }

    @Schema(name = "CategoryPayload", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record CategoryPayload(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String slug,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String description) {
    }

    @Schema(name = "CategoryListResponse", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record CategoryListResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CategoryPayload> categories) {
    }

    @Schema(
            name = "AuthorPayload",
            description = "익명이면 `id`·`nickname` 이 비고 `alias` 만 온다.\n\n"
                    + "익명 글에 실제 user id 를 실어 보내면 화면에 \"익명\" 이라 적혀 있어도 클라이언트가\n"
                    + "같은 id 로 다른 글과 묶는다. 그래서 아예 담지 않는다.",
            additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record AuthorPayload(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String nickname,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String alias) {
    }

    @Schema(name = "PostPayload", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PostPayload(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean anonymous,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String categorySlug,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String categoryName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AuthorPayload author,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                    description = "화면에 적을 작성자 이름. 프로필의 공개 이름(챌린지와 같다, 없으면 \"배우\"), "
                            + "탈퇴했으면 \"탈퇴한 사용자\", 익명 글이면 \"익명\"")
            String authorName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"visible", "hidden"},
                    description = "hidden 은 신고·운영으로 가려진 내 글이다. 남에게는 아예 오지 않는다")
            String status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "제목 없는 글은 빈 문자열이다") String title,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String body,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int likeCount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int commentCount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int viewCount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean likedByMe,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean mine,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "mine 과 같다")
            @JsonProperty("is_mine") boolean isMine,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "붙은 사진(보여 줄 순서, 0~5장). 목록의 각 글에도 전부 온다")
            List<PostImagePayload> images,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime createdAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime updatedAt,
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true)
            FeedbackRequestPayload feedbackRequest,
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true,
                    description = "글이 묶인 공개 챌린지의 대사(SOMA-1308). 묶이지 않은 글·가려지거나 지워진 챌린지는 null")
            ChallengeLinePayload challenge,
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true,
                    description = "연습 파트너 모집 글이면 모집 정보(필요한 역할·시간대·연습 방식·모집 상태), 일반 글이면 null. "
                            + "모집 글인지는 이 칸의 유무로만 안다(제목의 단어로 가르지 않는다)")
            PartnerRecruitmentPayload partnerRecruitment) {
    }

    @Schema(name = "FeedbackRequestPayload", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record FeedbackRequestPayload(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"shared", "withdrawn"})
            String videoStatus) {
    }

    @Schema(name = "FeedbackRequestCreate", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record FeedbackRequestCreate(
            @NotNull @Schema(description = "내 보관함 영상 id. 영상은 복사되지 않고 가리켜진다") UUID videoId,
            @Schema(maxLength = 100, description = "비우면 기본 제목") String title,
            @NotNull @Schema(minLength = 1, maxLength = 5000, description = "궁금한 점") String question,
            @Schema(nullable = true, description = "기기가 만든 요청 id(선택). 같은 id·같은 본문의 재전송은 새로 쓰지 않고 처음 글을 200 으로 준다. "
                    + "본문이 다르면 422 request_fingerprint_mismatch")
            UUID requestId) {
    }

    @Schema(name = "FeedbackRequestCreated", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record FeedbackRequestCreated(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "올라간 요청 글 id. 내용은 GET /v2/community/posts/{post_id}") UUID postId) {
    }

    @Schema(name = "FeedbackVideoPayload", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record FeedbackVideoPayload(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"available", "withdrawn", "unavailable"},
                    description = "available 만 재생 주소가 있다. withdrawn 은 글쓴이가 철회, unavailable 은 원본이 삭제·파기됐거나 "
                            + "스토리지가 없는 경우")
            String status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "서명한 재생 주소(10분). 조회마다 새로 낸다")
            String playbackUrl,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Instant playbackExpiresAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Integer durationMs) {
    }

    @Schema(name = "CommunityChallengeLine", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record ChallengeLinePayload(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String line,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String work,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String character) {
    }

    @Schema(name = "PartnerRecruitmentPayload", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PartnerRecruitmentPayload(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "필요한 역할") String roles,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "가능한 시간대") String timeSlots,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"online", "in_person", "either"},
                    description = "연습 방식(온라인·대면·상관없음)")
            String practiceMode,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"open", "closed"},
                    description = "open 은 모집 중, closed 는 마감")
            String status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "마감한 시각. 모집 중이면 null")
            OffsetDateTime closedAt) {
    }

    @Schema(name = "PartnerRecruitmentWriteRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PartnerRecruitmentWriteRequest(
            @NotNull @Schema(minLength = 1, maxLength = 100) String title,
            @NotNull @Schema(minLength = 1, maxLength = 5000) String body,
            @NotNull @Schema(minLength = 1, maxLength = 100, description = "필요한 역할") String roles,
            @NotNull @Schema(minLength = 1, maxLength = 100, description = "가능한 시간대") String timeSlots,
            @NotNull @Schema(allowableValues = {"online", "in_person", "either"}) String practiceMode,
            @Schema(nullable = true, description = "기기가 만든 요청 id(선택). 같은 id·같은 본문의 재전송은 새로 쓰지 않고 처음 글을 200 으로 준다. "
                    + "본문이 다르면 422 request_fingerprint_mismatch")
            UUID requestId) {
    }

    @Schema(name = "CommunityPostImage", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record PostImagePayload(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                    description = "서명한 보기 주소(1시간). 스토리지가 없는 기동에서는 null")
            String url) {
    }

    @Schema(name = "CommunityImageUploadRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record ImageUploadRequest(
            @NotNull @Schema(allowableValues = {"image/jpeg", "image/png", "image/webp", "image/heic"})
            @JsonProperty("mime_type") String mimeType,
            @NotNull @PositiveOrZero @Schema(description = "바이트. 10MB(10485760)까지")
            @JsonProperty("size_bytes") BigInteger sizeBytes) {
    }

    @Schema(name = "CommunityImageUploadResponse", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record ImageUploadResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID imageId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이 주소로 PUT 한다(30분)") String uploadUrl,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "PUT 에 그대로 실을 헤더. 지금은 Content-Type 하나다")
            Map<String, String> uploadHeaders,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant expiresAt) {
    }

    @Schema(name = "PostListResponse", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PostListResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PostPayload> posts,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String nextCursor) {
    }

    @Schema(name = "PostWriteRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PostWriteRequest(
            @NotNull @Schema(minLength = 1) String categorySlug,
            @Schema(maxLength = 100, description = "선택. 칸을 빼거나 비우거나 공백만 보내면 제목 없는 글이다(응답 title 은 빈 문자열)") String title,
            @NotNull @Schema(minLength = 1, maxLength = 5000) String body,
            @Schema(defaultValue = "false") Boolean anonymous,
            @Schema(description = "붙일 사진 id(POST /v2/community/images 로 받은 것). 순서 = 보여 줄 순서, 0~5장. "
                    + "6장 이상은 400 too_many_images, 남의 것·없는 것·다른 글에 붙은 것·올라오지 않은 것은 400 invalid_image")
            List<UUID> imageIds,
            @Schema(nullable = true, description = "글을 묶을 공개 챌린지 id(대사별 이야기, SOMA-1308). 없으면 일반 게시판 글. "
                    + "없거나 공개가 아니면 404 challenge_not_found. 글을 만든 뒤에는 바꾸지 않는다")
            UUID challengeId,
            @Schema(nullable = true, description = "기기가 만든 요청 id(선택). 같은 id·같은 본문의 재전송은 새로 쓰지 않고 처음 글을 200 으로 준다. "
                    + "본문이 다르면 422 request_fingerprint_mismatch")
            UUID requestId) {
        PostWriteRequest {
            // 트리 선검증이 명시적 null 을 거부한 뒤이므로 여기의 null 은 키 생략만 뜻한다.
            anonymous = anonymous == null ? Boolean.FALSE : anonymous;
        }
    }

    @Schema(name = "PostUpdateRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record PostUpdateRequest(
            @Schema(maxLength = 100, description = "선택. 칸을 빼거나 비우거나 공백만 보내면 제목 없는 글이다(응답 title 은 빈 문자열)") String title,
            @NotNull @Schema(minLength = 1, maxLength = 5000) String body,
            @Schema(description = "보내면 글의 사진을 이 목록(순서 = 보여 줄 순서, 0~5장)으로 바꾼다. 빠진 사진은 떼고 지운다. "
                    + "칸을 빼면 사진은 그대로다")
            @JsonProperty("image_ids") List<UUID> imageIds) {
    }

    @Schema(name = "CommentPayload", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record CommentPayload(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID postId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean anonymous,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AuthorPayload author,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                    description = "화면에 적을 작성자 이름. 공개 이름, 탈퇴했으면 \"탈퇴한 사용자\", "
                            + "익명 댓글이면 별칭(\"글쓴이\"·\"익명N\")")
            String authorName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"visible", "hidden"},
                    description = "hidden 은 신고·운영으로 가려진 내 댓글이다. 남에게는 오지 않는다")
            String status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String body,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean mine,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "mine 과 같다")
            @JsonProperty("is_mine") boolean isMine,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime createdAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime updatedAt,
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true,
                    description = "답글이면 아래에 묶일 상위 댓글의 id(한 단계). 일반 댓글은 null")
            UUID parentCommentId,
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                    description = "true 면 지워졌거나 가려진 상위 댓글의 빈자리다(본문은 안내 문구, 작성자 없음). 답글 묶음을 잇는 용도이고 신고·삭제할 수 없다")
            boolean placeholder) {
    }

    @Schema(name = "CommentListResponse", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record CommentListResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CommentPayload> comments,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String nextCursor) {
    }

    @Schema(name = "CommentWriteRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record CommentWriteRequest(
            @NotNull @Schema(minLength = 1, maxLength = 1000) String body,
            @Schema(defaultValue = "false") Boolean anonymous,
            @Schema(nullable = true, description = "답하려는 댓글의 id. 보내면 그 댓글 아래 답글로 달리고(답글에 답하면 같은 묶음), 안 보내면 일반 댓글이다")
            @JsonProperty("parent_comment_id") UUID parentCommentId,
            @Schema(nullable = true, description = "기기가 만든 요청 id(선택). 같은 id·같은 본문의 재전송은 새로 쓰지 않고 처음 댓글을 200 으로 준다. "
                    + "본문이 다르면 422 request_fingerprint_mismatch")
            @JsonProperty("request_id") UUID requestId) {
        CommentWriteRequest {
            anonymous = anonymous == null ? Boolean.FALSE : anonymous;
        }
    }

    @Schema(name = "LikeResponse", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record LikeResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int likeCount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean likedByMe) {
    }

    @Schema(name = "ReportRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record ReportRequest(
            @NotNull @Schema(allowableValues = {"post", "comment"}) String targetType,
            @NotNull UUID targetId,
            @NotNull @Schema(allowableValues = {
                    "copyright", "inappropriate", "spam", "duplicate", "other", "abuse", "sexual", "privacy"})
            String reason,
            @Schema(nullable = true, maxLength = 500) String detail) {
    }

    @Schema(name = "BlockRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record BlockRequest(@NotNull UUID userId) {
    }
}
