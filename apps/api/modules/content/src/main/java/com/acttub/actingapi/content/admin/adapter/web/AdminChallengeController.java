package com.acttub.actingapi.content.admin.adapter.web;

import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.bounded;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.parseActors;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.privateNoStore;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.queryError;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.community.challenge.app.ChallengeRepository.Card;
import com.acttub.actingapi.community.challenge.app.ChallengeRepository.Draft;
import com.acttub.actingapi.community.challenge.app.ChallengeService;
import com.acttub.actingapi.community.challenge.app.ReactionService;
import com.acttub.actingapi.community.challenge.app.ReportRepository.AdminReport;
import com.acttub.actingapi.community.challenge.app.ReportRepository.AdminReportPage;
import com.acttub.actingapi.content.admin.app.AdminMetrics.AdminChallengePage;
import com.acttub.actingapi.content.admin.app.AdminMetrics.AdminChallengePlayback;
import com.acttub.actingapi.content.admin.app.AdminMetrics.AdminChallengeVideoPage;
import com.acttub.actingapi.content.admin.app.AdminMetrics;
import com.acttub.actingapi.content.admin.app.AdminService;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.web.ApiValidationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/** 챌린지를 만들고 검토하고 참여 영상·댓글·신고를 읽는 운영 경로. */
@RestController
@RequestMapping("/v2/admin")
@ConditionalOnExpression(AdminService.ENABLED_WHEN)
@Access(AccessLevel.OPERATOR)
class AdminChallengeController {
    private static final int MAX_CHALLENGES = 100;
    private static final int MAX_CHALLENGE_VIDEOS = 100;
    private static final int MAX_CHALLENGE_COMMENTS = 200;

    private final AdminService admin;
    private final ChallengeService challenges;
    private final ReactionService reactions;

    AdminChallengeController(AdminService admin, ChallengeService challenges, ReactionService reactions) {
        this.admin = admin;
        this.challenges = challenges;
        this.reactions = reactions;
    }

    @Schema(name = "AdminChallengeCreateRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record ChallengeCreate(@NotNull UUID requestId,
            @NotNull String line, @NotNull String work,
            String character, String sceneNote, @NotNull Integer durationDays,
            String origin, @Schema(nullable = true, type = "string", format = "date") String featuredOn) { }

    @PostMapping("/challenges")
    @Operation(summary = "Create Team Challenge", operationId = "create_team_challenge_v2_admin_challenges_post", tags = "admin")
    @ApiResponse(responseCode = "201", description = "Created", content = @Content(schema = @Schema(implementation = Card.class)))
    @ApiResponse(responseCode = "200", description = "Replay", content = @Content(schema = @Schema(implementation = Card.class)))
    ResponseEntity<Card> createChallenge(
            @Valid @RequestBody ChallengeCreate body) {
        if (body.origin() != null && !"team".equals(body.origin())) throw ApiValidationException.valueError(
                List.of("body", "origin"), "Value error, admin challenges must have origin team", body.origin());
        var result = challenges.createTeam(body.requestId(), new Draft(
                body.line(), body.work(), body.character(), body.sceneNote(), body.durationDays()), featuredDate(body.featuredOn()));
        return ResponseEntity.status(result.created() ? 201 : 200).body(result.card());
    }

    private static LocalDate featuredDate(String value) {
        if (value == null) return null;
        try { return LocalDate.parse(value); }
        catch (DateTimeParseException invalid) {
            throw ApiValidationException.valueError(List.of("body", "featured_on"), "Value error, invalid date", value);
        }
    }

    @Operation(
            summary = "List Challenges",
            description = """
                    삭제되지 않은 챌린지 전부를 진행 중 → 예정 → 종료 순으로 읽는다. 팀 계정이 연 챌린지도
                    싣고 host_is_team 으로 표시한다. 챌린지는 앱에 공개되는 글이라 대사·작품·인물을 싣지만
                    주최자는 가명뿐이다. live 운영 조회 전용이며 저장본(ops-core)에는 대사를 넣지 않는다.""",
            operationId = "list_challenges_v2_admin_challenges_get",
            tags = "admin")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = AdminChallengePage.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @GetMapping("/challenges")
    ResponseEntity<AdminChallengePage> listChallenges(
            @Parameter(schema = @Schema(
                    type = "integer",
                    minimum = "1",
                    maximum = "100",
                    exclusiveMinimum = false,
                    exclusiveMaximum = false,
                    defaultValue = "50"))
            @RequestParam(name = "limit", defaultValue = "50") String rawLimit,
            @Parameter(description = "팀으로 볼 배우 가명(8자리 16진)을 쉼표로", schema = @Schema(type = "string"))
            @RequestParam(name = "exclude_actors", required = false) String rawExcludeActors) {
        int limit = bounded(rawLimit, "limit", MAX_CHALLENGES);
        return privateNoStore(admin.challenges(limit, parseActors(rawExcludeActors)));
    }

    @Schema(name = "ChallengeModerationRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record Moderation(@NotNull String moderation) { }

    @PatchMapping("/challenges/{id}/moderation")
    @Operation(summary = "Moderate Challenge", operationId = "moderate_challenge_v2_admin_challenges__id__moderation_patch", tags = "admin")
    Card moderateChallenge(
            @PathVariable UUID id,
            @Valid @RequestBody Moderation body) {
        return challenges.moderate(id, body.moderation());
    }

    @Operation(
            summary = "Challenge Videos",
            description = """
                    공개·비공개 챌린지 참여 영상을 최신순으로 읽는다. 팀 이메일과 exclude_actors 배우는
                    항상 제외하며, 삭제된 참여작·삭제된 챌린지도 제외한다. raw user id·이메일·자유 텍스트·
                    원본 object key·재생 URL은 목록에 싣지 않는다.""",
            operationId = "challenge_videos_v2_admin_challenge_videos_get",
            tags = "admin")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = AdminChallengeVideoPage.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @GetMapping("/challenge-videos")
    ResponseEntity<AdminChallengeVideoPage> challengeVideos(
            @Parameter(schema = @Schema(
                    type = "integer",
                    minimum = "1",
                    maximum = "100",
                    exclusiveMinimum = false,
                    exclusiveMaximum = false,
                    defaultValue = "50"))
            @RequestParam(name = "limit", defaultValue = "50") String rawLimit,
            @Parameter(description = "제외할 배우 가명(8자리 16진)을 쉼표로", schema = @Schema(type = "string"))
            @RequestParam(name = "exclude_actors", required = false) String rawExcludeActors,
            @Parameter(schema = @Schema(type = "string", allowableValues = {"all", "public", "private"},
                    defaultValue = "all"))
            @RequestParam(name = "visibility", defaultValue = "all") String rawVisibility) {
        int limit = bounded(rawLimit, "limit", MAX_CHALLENGE_VIDEOS);
        return privateNoStore(admin.challengeVideos(
                limit,
                parseActors(rawExcludeActors),
                parseVisibility(rawVisibility)));
    }

    private static String parseVisibility(String raw) {
        String visibility = raw.strip().toLowerCase(Locale.ROOT);
        if ("all".equals(visibility) || "public".equals(visibility) || "private".equals(visibility)) {
            return visibility;
        }
        throw queryError("literal_error", "visibility", "Input should be 'all', 'public' or 'private'", raw,
                Map.of("expected", "'all', 'public' or 'private'"));
    }

    @Operation(
            summary = "Challenge Video Playback",
            description = """
                    목록의 raw 참여작 id 하나를 받아 600초 재생 URL을 만든다. 팀 이메일·exclude_actors,
                    삭제된 참여작·삭제된 챌린지·없거나 파기된 영상은 존재를 구분하지 않고 404다.""",
            operationId = "challenge_video_playback_v2_admin_challenge_videos__id__playback_get",
            tags = "admin")
    @ApiResponse(
            responseCode = "200",
            description = "Successful Response",
            content = @Content(schema = @Schema(implementation = AdminChallengePlayback.class)))
    @GetMapping("/challenge-videos/{id}/playback")
    ResponseEntity<AdminChallengePlayback> challengeVideoPlayback(
            @PathVariable UUID id,
            @Parameter(description = "제외할 배우 가명(8자리 16진)을 쉼표로", schema = @Schema(type = "string"))
            @RequestParam(name = "exclude_actors", required = false) String rawExcludeActors) {
        return privateNoStore(admin.challengeVideoPlayback(id, parseActors(rawExcludeActors)));
    }

    @Operation(
            summary = "List Challenge Comments",
            description = """
                    챌린지 참여작에 달린 댓글을 최근 순으로 읽는다. 댓글은 앱에서 보이는 글이라 본문을 싣지만
                    작성자·참여작 주인은 가명뿐이다. 팀 댓글·팀 참여작 댓글도 빼지 않고 actor_is_team·entry_is_team 으로
                    표시한다. 지워진 댓글·삭제된 참여작·삭제된 챌린지는 뺀다. live 운영 조회 전용이다.""",
            operationId = "list_challenge_comments_v2_admin_challenge_comments_get",
            tags = "admin")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = AdminMetrics.AdminChallengeCommentPage.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @GetMapping("/challenge-comments")
    ResponseEntity<AdminMetrics.AdminChallengeCommentPage> challengeComments(
            @Parameter(schema = @Schema(
                    type = "integer",
                    minimum = "1",
                    maximum = "200",
                    exclusiveMinimum = false,
                    exclusiveMaximum = false,
                    defaultValue = "100"))
            @RequestParam(name = "limit", defaultValue = "100") String rawLimit,
            @Parameter(description = "팀으로 볼 배우 가명(8자리 16진)을 쉼표로", schema = @Schema(type = "string"))
            @RequestParam(name = "exclude_actors", required = false) String rawExcludeActors) {
        int limit = bounded(rawLimit, "limit", MAX_CHALLENGE_COMMENTS);
        return privateNoStore(admin.challengeComments(limit, parseActors(rawExcludeActors)));
    }

    @GetMapping("/reports")
    @Operation(summary = "List Challenge Reports", operationId = "list_reports_v2_admin_reports_get", tags = "admin",
            description = "접수순 50개씩. 신고 당시와 지금의 캡션·댓글·대사, 남은 처리 전 신고 수, 24·72시간 목표 시각을 함께 본다.")
    AdminReportPage reports(
            @RequestParam(defaultValue = "received") String status,
            @RequestParam(required = false) String cursor) {
        return reactions.adminReports(status, cursor);
    }

    @Schema(name = "AdminReportResolution", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Resolution(@NotNull @Schema(allowableValues = {"kept_hidden", "dismissed"}) String resolution,
            @NotNull @Schema(description = "처리한 운영자") String reviewer,
            @Schema(nullable = true) String note) { }

    @PatchMapping("/reports/{id}")
    @Operation(summary = "Resolve Challenge Report", operationId = "resolve_report_v2_admin_reports__id__patch", tags = "admin",
            description = """
                    dismissed 는 그 대상에 처리 전 신고가 남지 않았을 때만 운영 숨김을 푼다(작성자의 비공개·삭제와
                    챌린지 종료는 그대로). kept_hidden 은 숨김(챌린지는 검토)을 유지한다. 이미 처리한 신고는 422
                    report_already_reviewed.""")
    AdminReport resolveReport(
            @PathVariable UUID id,
            @Valid @RequestBody Resolution body) {
        return reactions.resolve(id, body.resolution(), body.reviewer(), body.note());
    }
}
