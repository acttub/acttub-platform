package com.acttub.actingapi.community.challenge;

import java.util.UUID;
import com.acttub.actingapi.community.challenge.ReactionRepository.BlockedUsers;
import com.acttub.actingapi.community.challenge.ReactionRepository.UserBlockState;
import com.acttub.actingapi.community.challenge.ReactionRepository.EntryComment;
import com.acttub.actingapi.community.challenge.ReactionRepository.EntryCommentPage;
import com.acttub.actingapi.community.challenge.ReactionRepository.EntryLikeState;
import com.acttub.actingapi.community.challenge.ReactionRepository.EntrySaveState;
import com.acttub.actingapi.community.challenge.ReactionRepository.SavedChallengeEntries;
import com.acttub.actingapi.community.challenge.ReportRepository.ReportReceipt;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 좋아요·저장·댓글·차단·신고 (challenge.react, challenge.block, challenge.report). 한국어 앱 회원 전용이다. */
@Tag(name = "v2-challenges")
@RestController
@RequestMapping("/v2")
@Access(AccessLevel.PROTECTED)
class ReactionController {
    private final ReactionService reactions;
    private final ChallengeMembers members;

    ReactionController(ReactionService reactions, ChallengeMembers members) {
        this.reactions = reactions;
        this.members = members;
    }

    record EntryCommentCreateRequest(@NotNull UUID requestId,
                       @NotNull @Schema(description = "앞뒤 공백을 걷고 1~500자(코드 포인트)") String body) { }

    record ChallengeReportRequest(@NotNull UUID requestId,
                      @NotNull @Schema(allowableValues = {"entry", "comment", "challenge"}) String targetType,
                      @NotNull UUID targetId,
                      @NotNull @Schema(allowableValues = {"copyright", "inappropriate", "spam", "duplicate", "other"}) String reason,
                      @Schema(nullable = true, description = "200자(코드 포인트)까지") String note) { }

    private static final String REACTION = """
            보는 사람에게 보이는 참여작에만 된다 — 비공개·삭제·숨김·review·hidden 챌린지·차단 관계는 404. 켜기·끄기는 멱등이다.""";

    @PutMapping("/entries/{id}/like")
    @Operation(description = REACTION
            + " 자기 참여작은 422 self_like. 종료 뒤에도 되지만 저장된 최종 순위는 바뀌지 않는다.")
    EntryLikeState likeEntry(@PathVariable UUID id, HttpServletRequest request) {
        return reactions.like(members.member(request), id, true);
    }

    @DeleteMapping("/entries/{id}/like")
    @Operation(description = REACTION)
    EntryLikeState unlikeEntry(@PathVariable UUID id, HttpServletRequest request) {
        return reactions.like(members.member(request), id, false);
    }

    @PutMapping("/entries/{id}/save")
    @Operation(description = REACTION
            + " 자기 참여작은 422 self_save. 랭킹·알림에 반영하지 않는다.")
    EntrySaveState saveEntry(@PathVariable UUID id, HttpServletRequest request) {
        return reactions.save(members.member(request), id, true);
    }

    @DeleteMapping("/entries/{id}/save")
    @Operation(description = REACTION)
    EntrySaveState unsaveEntry(@PathVariable UUID id, HttpServletRequest request) {
        return reactions.save(members.member(request), id, false);
    }

    @GetMapping("/me/saved-entries")
    @Operation(description = "저장순 20개씩. 비공개·숨김·차단으로 지금 볼 수 없는 것은 빠지고 행은 남는다(다시 보이면 돌아온다).")
    SavedChallengeEntries listSavedEntries(@RequestParam(required = false) String cursor, HttpServletRequest request) {
        return reactions.saved(members.member(request), cursor);
    }

    @GetMapping("/entries/{id}/comments")
    @Operation(summary = "List Entry Comments",
            description = """
                    최신순 20개씩. 차단 관계의 댓글과 숨겨진 남의 댓글은 빠지고, 신고로 숨겨진 내 댓글은 status hidden 으로
                    나에게만 온다. 부모 참여작이 보이지 않으면 404.""")
    EntryCommentPage listComments(
            @PathVariable UUID id, @RequestParam(required = false) String cursor,
            HttpServletRequest request) {
        return reactions.comments(members.member(request), id, cursor);
    }

    @PostMapping("/entries/{id}/comments")
    @Operation(summary = "Create Entry Comment",
            description = "자기 참여작에도 쓸 수 있다. 하루 100개(429 daily_comment_limit). 같은 request_id·같은 본문은 같은 댓글(200).")
    @ApiResponse(responseCode = "201", description = "Created")
    @ApiResponse(responseCode = "200", description = "Replay")
    ResponseEntity<EntryComment> createComment(
            @PathVariable UUID id, @Valid @RequestBody EntryCommentCreateRequest body,
            HttpServletRequest request) {
        var result = reactions.comment(members.member(request), id, body.requestId(), body.body());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.comment());
    }

    @DeleteMapping("/comments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete Entry Comment", description = "본인 댓글만(남의 것 404). 본문을 파기하고 목록에서 뺀다.")
    void deleteComment(@PathVariable UUID id, HttpServletRequest request) { reactions.deleteComment(members.member(request), id); }

    @PutMapping("/me/blocks/{user_id}")
    @Operation(description = "상대에게 알리지 않는다. 자기 자신 422 self_block, 없는 회원 404. 멱등이다.")
    UserBlockState blockUser(@PathVariable("user_id") UUID userId, HttpServletRequest request) {
        return reactions.block(members.member(request), userId, true);
    }

    @DeleteMapping("/me/blocks/{user_id}")
    @Operation(description = "멱등이다. 없는 차단을 풀어도 200.")
    UserBlockState unblockUser(@PathVariable("user_id") UUID userId, HttpServletRequest request) {
        return reactions.block(members.member(request), userId, false);
    }

    @GetMapping("/me/blocks")
    @Operation(summary = "List Blocked Users")
    BlockedUsers listBlocks(HttpServletRequest request) { return reactions.blocks(members.member(request)); }

    @PostMapping("/reports")
    @Operation(summary = "Report Challenge Content",
            description = """
                    참여작·댓글·챌린지 신고. 지금 볼 수 있는 대상만(아니면 404) 되고 본인 것은 422 self_report, 하루 21번째는 429
                    daily_report_limit. 참여작·댓글은 접수와 함께 숨겨지고, 챌린지는 서로 다른 세 사람의 처리 전 신고가 모이면
                    검토로 넘어간다. 같은 대상의 재신고는 먼저 낸 신고(200)다.""")
    @ApiResponse(responseCode = "201", description = "Created")
    @ApiResponse(responseCode = "200", description = "Replay")
    ResponseEntity<ReportReceipt> createChallengeReport(
            @Valid @RequestBody ChallengeReportRequest body,
            HttpServletRequest request) {
        var result = reactions.report(members.member(request), body.requestId(), body.targetType(), body.targetId(), body.reason(),
                body.note());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.receipt());
    }
}
