package com.acttub.actingapi.community.community.adapter.web;

import static com.acttub.actingapi.community.community.adapter.web.CommunityDtos.*;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.community.community.app.FeedbackRequestService;
import com.acttub.actingapi.community.community.app.Written;
import com.acttub.actingapi.community.community.domain.CommunityPost;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.web.ApiValidationException;
import com.acttub.actingapi.platform.web.PythonText;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 연습 영상 피드백 요청(community.feedback, SOMA-1307). 글 쓰기·목록·상세·댓글은 기존 게시판 주소를 그대로 쓰고, 이 컨트롤러는
 * 영상을 붙여 올리기, 재생 주소 받기, 공개 철회만 맡는다. 회원 전용·게이트는 게시판과 같다.
 */
@RestController
@RequestMapping(value = "/v2/community", produces = MediaType.APPLICATION_JSON_VALUE)
@Access(AccessLevel.PROTECTED)
class FeedbackRequestController {
    private final FeedbackRequestService feedback;
    private final AccessGate auth;

    FeedbackRequestController(FeedbackRequestService feedback, AccessGate auth) {
        this.feedback = feedback;
        this.auth = auth;
    }

    @Operation(
            summary = "Create Feedback Request",
            description = "내 연습 영상을 가리키는 피드백 요청 글(분류 question)을 올린다. 영상은 복사되지 않는다. "
                    + "404 video_not_found(없거나 남의 영상), 422 video_not_ready(파일이 파기됨), 422 community_contact_info.",
            operationId = "create_feedback_request_v2_community_feedback_requests_post",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Replay",
                content = @Content(schema = @Schema(implementation = FeedbackRequestCreated.class))),
        @ApiResponse(
                responseCode = "201",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = FeedbackRequestCreated.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @PostMapping(value = "/feedback-requests", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<FeedbackRequestCreated> create(@Valid @RequestBody FeedbackRequestCreate body, HttpServletRequest request) {
        UUID authorId = auth.gatedUser(request).id();
        String title = body.title() == null ? null : PythonText.strip(body.title());
        if (title != null && title.length() > 100) {
            throw ApiValidationException.valueError(List.of("body", "title"),
                    "Value error, title must be at most 100 characters", body.title());
        }
        String question = PythonText.strip(body.question());
        if (question == null || question.isEmpty() || question.length() > 5000) {
            throw ApiValidationException.valueError(List.of("body", "question"),
                    "Value error, question must be 1 to 5000 characters", body.question());
        }
        Written<CommunityPost> written = feedback.create(authorId, body.videoId(), title, question, body.requestId());
        return ResponseEntity.status(written.created() ? 201 : 200)
                .body(new FeedbackRequestCreated(written.value().id()));
    }

    @Operation(
            summary = "Get Feedback Video",
            description = "요청 글의 영상 재생 주소(10분)를 새로 낸다. 글을 볼 수 있는 회원에게만 나가고, 철회·원본 삭제·파기면 "
                    + "status 가 withdrawn·unavailable 이며 주소가 없다. 피드백 요청이 아닌 글은 404 post_not_found.",
            operationId = "get_feedback_video_v2_community_posts__post_id__feedback_video_get",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = FeedbackVideoPayload.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @GetMapping("/posts/{post_id}/feedback-video")
    FeedbackVideoPayload video(@PathVariable("post_id") UUID postId, HttpServletRequest request) {
        FeedbackRequestService.Playback playback = feedback.playback(postId, auth.gatedUser(request).id());
        return new FeedbackVideoPayload(
                playback.status(), playback.playbackUrl(), playback.playbackExpiresAt(), playback.durationMs());
    }

    @Operation(
            summary = "Withdraw Feedback Video",
            description = "글쓴이가 영상 공개를 철회한다. 글과 댓글은 남고 영상만 보이지 않는다. 이미 철회했어도 204. "
                    + "남의 글은 403 not_author, 피드백 요청이 아닌 글은 404 post_not_found.",
            operationId = "withdraw_feedback_video_v2_community_posts__post_id__feedback_video_delete",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Successful Response"),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @DeleteMapping("/posts/{post_id}/feedback-video")
    ResponseEntity<Void> withdraw(@PathVariable("post_id") UUID postId, HttpServletRequest request) {
        feedback.withdraw(postId, auth.gatedUser(request).id());
        return ResponseEntity.noContent().build();
    }
}
