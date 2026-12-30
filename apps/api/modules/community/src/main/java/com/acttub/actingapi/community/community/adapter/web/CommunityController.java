package com.acttub.actingapi.community.community.adapter.web;

import static com.acttub.actingapi.community.community.adapter.web.CommunityDtos.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.community.community.app.CommunityImageKeys;
import com.acttub.actingapi.community.community.app.CommunityImageService;
import com.acttub.actingapi.community.community.app.CommunityRepository;
import com.acttub.actingapi.community.community.app.CommunityService;
import com.acttub.actingapi.community.community.app.Written;
import com.acttub.actingapi.community.community.app.FeedbackRequestService;
import com.acttub.actingapi.community.community.app.Page;
import com.acttub.actingapi.community.community.app.PartnerRecruitmentService;
import com.acttub.actingapi.community.community.domain.CommunityComment;
import com.acttub.actingapi.community.community.domain.CommunityPost;
import com.acttub.actingapi.community.community.domain.PartnerRecruitment;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.web.ApiValidationException;
import com.acttub.actingapi.platform.web.PythonText;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 커뮤니티의 HTTP 문.
 *
 * <p>남은 일은 셋이다 — 요청 주체를 확인하고, 파이썬과 같은 형태의 422 를 만들고, 도메인 객체를
 * 응답 DTO 로 옮기는 것. <b>없음·소유권·중복은 서비스가 {@code ApiException} 으로 던지고
 * {@code platform/web/ApiErrorAdvice} 가 받는다</b> — 종전에 여기 있던 {@code try/catch} 열셋이
 * 저장소 예외를 오류 코드로 옮기고 있었고, 그래서 같은 예외가 자리마다 다른 뜻을 갖는 것을
 * 이 파일을 읽어야만 알 수 있었다.
 *
 * <p>검증이 여기 남은 이유는 그 형태가 <b>HTTP 계약</b>이어서다. {@code loc}·{@code ctx} 까지
 * FastAPI 가 내던 것과 같아야 하며, 그것은 규칙이 아니라 문의 모양이다.
 */
@RestController
@RequestMapping(value = "/v2/community", produces = MediaType.APPLICATION_JSON_VALUE)
@Access(AccessLevel.PROTECTED)
class CommunityController {
    private static final Set<String> REPORT_TARGETS = Set.of("post", "comment");
    /** 챌린지 신고와 같은 다섯(copyright·inappropriate·spam·duplicate·other)에 옛 게시판 앱의 값(abuse·sexual·privacy)을 더 받는다. */
    private static final Set<String> REPORT_REASONS = Set.of(
            "copyright", "inappropriate", "spam", "duplicate", "other", "abuse", "sexual", "privacy");
    private static final String REPORT_REASONS_EXPECTED =
            "'copyright', 'inappropriate', 'spam', 'duplicate', 'other', 'abuse', 'sexual' or 'privacy'";

    private final CommunityService community;
    private final CommunityImageService images;
    private final PartnerRecruitmentService recruitments;
    private final AccessGate auth;
    private final FeedbackRequestService feedback;

    CommunityController(
            CommunityService community,
            CommunityImageService images,
            PartnerRecruitmentService recruitments,
            FeedbackRequestService feedback,
            AccessGate auth) {
        this.feedback = feedback;
        this.community = community;
        this.images = images;
        this.recruitments = recruitments;
        this.auth = auth;
    }

    @Operation(
            summary = "Begin Community Image Upload",
            description = """
                    글에 붙일 사진 한 장을 올릴 자리. 받은 upload_url 로 upload_headers 를 실어 PUT 한 뒤 글 쓰기·고치기의 \
                    image_ids 에 넣는다. JPEG·PNG·WebP·HEIC 만(아니면 415 unsupported_media_type), 10MB 까지(넘으면 413 \
                    upload_too_large). 글에 붙지 않은 올리기가 20장이면 429 too_many_pending_images. 붙지 않은 채 24시간이 \
                    지나면 지워진다.""",
            operationId = "begin_community_image_v2_community_images_post",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponse(
            responseCode = "201",
            description = "Created",
            content = @Content(schema = @Schema(implementation = ImageUploadResponse.class)))
    @PostMapping(value = "/images", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ImageUploadResponse> beginImageUpload(
            @Valid @RequestBody ImageUploadRequest body, HttpServletRequest request) {
        CommunityImageService.NewImageUpload upload =
                images.begin(viewerId(request), body.mimeType(), body.sizeBytes());
        return ResponseEntity.status(201).body(new ImageUploadResponse(
                upload.imageId(), upload.uploadUrl(), Map.of("Content-Type", upload.mimeType()), upload.expiresAt()));
    }

    @Operation(
            summary = "Complete Community Image Upload",
            description = """
                    올라온 것을 확인한다(포트폴리오 사진과 같은 단계). 건너뛰어도 글에 붙일 때 서버가 확인한다. 다시 불러도 \
                    같다. 없는 사진 404 community_image_not_found, 시한 지남 409 upload_intent_expired, 아직 안 올라옴 409 \
                    upload_not_found, 크기 다름 409 upload_size_mismatch.""",
            operationId = "complete_community_image_v2_community_images__image_id__complete_post",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @PostMapping("/images/{image_id}/complete")
    PostImagePayload completeImageUpload(@PathVariable("image_id") UUID imageId, HttpServletRequest request) {
        CommunityImageService.ImageView view = images.complete(viewerId(request), imageId);
        return new PostImagePayload(view.id(), view.url());
    }

    @Operation(
            summary = "List Categories",
            operationId = "list_categories_v2_community_categories_get",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponse(
            responseCode = "200",
            description = "Successful Response",
            content = @Content(schema = @Schema(implementation = CategoryListResponse.class)))
    @GetMapping("/categories")
    CategoryListResponse listCategories(HttpServletRequest request) {
        viewerId(request);
        return new CategoryListResponse(community.listCategories().stream()
                .map(category -> new CategoryPayload(
                        category.slug(), category.name(), category.description()))
                .toList());
    }

    @Operation(
            summary = "List Posts",
            operationId = "list_posts_v2_community_posts_get",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = PostListResponse.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @GetMapping("/posts")
    PostListResponse listPosts(
            @Parameter(schema = @Schema(nullable = true))
            @RequestParam(required = false) String category,
            @Parameter(schema = @Schema(nullable = true))
            @RequestParam(required = false) String cursor,
            @Parameter(schema = @Schema(nullable = true), description = "이 공개 챌린지(대사)에 묶인 글만 본다(SOMA-1308)")
            @RequestParam(name = "challenge_id", required = false) UUID challengeId,
            // type 을 적지 않으면 @Schema 가 파라미터 타입을 덮어써 string 으로 문서화된다.
            @Parameter(schema = @Schema(
                    type = "integer",
                    nullable = true,
                    minimum = "1",
                    maximum = "50",
                    exclusiveMinimum = false,
                    exclusiveMaximum = false))
            @RequestParam(required = false) Integer limit,
            @Parameter(description = "true 면 모집 중인 연습 파트너 모집 글만(마감한 글·일반 글은 빠진다)")
            @RequestParam(required = false, defaultValue = "false") boolean recruiting,
            HttpServletRequest request) {
        UUID viewerId = viewerId(request);
        validateLimit(limit);
        Page<CommunityPost> page = community.listPosts(
                viewerId, category, challengeId, cursor, limit, recruiting);
        List<UUID> ids = page.items().stream().map(CommunityPost::id).toList();
        Map<UUID, PartnerRecruitment> recruitment = recruitments.find(ids);
        Map<UUID, String> shares = feedback.shareStatuses(ids);
        return new PostListResponse(
                page.items().stream().map(post -> postPayload(post, recruitment, shares)).toList(),
                page.nextCursor());
    }

    @Operation(
            summary = "Create Partner Recruitment Post",
            description = """
                    연습 파트너 모집 글을 자유 칸에 쓴다(실명만). 필요한 역할·가능한 시간대·연습 방식을 함께 받고, 글과 모집 정보가 \
                    한 번에 남는다. 제목·본문·역할·시간대에 연락처가 있으면 422 community_contact_info, 모집 칸이 비었거나 연습 \
                    방식이 셋 중 하나가 아니면 400 invalid_recruitment. 연락은 글쓴이 이름의 1:1 메시지로 한다.""",
            operationId = "create_partner_recruitment_v2_community_partner_recruitments_post",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponse(
            responseCode = "200",
            description = "Replay",
            content = @Content(schema = @Schema(implementation = PostPayload.class)))
    @ApiResponse(
            responseCode = "201",
            description = "Created",
            content = @Content(schema = @Schema(implementation = PostPayload.class)))
    @PostMapping(value = "/partner-recruitments", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PostPayload> createPartnerRecruitment(
            @Valid @RequestBody PartnerRecruitmentWriteRequest body, HttpServletRequest request) {
        UUID authorId = viewerId(request);
        Written<CommunityPost> written = recruitments.create(
                authorId,
                trimmed("title", body.title()),
                trimmed("body", body.body()),
                trimmed("roles", body.roles()),
                trimmed("time_slots", body.timeSlots()),
                body.practiceMode(),
                body.requestId());
        return written(written, postPayload(written.value()));
    }

    @Operation(
            summary = "Close Partner Recruitment",
            description = """
                    모집을 마감한다. 글쓴이만 할 수 있고(남이면 403 not_author), 모집 글이 아니거나 지워진 글이면 404 \
                    post_not_found. 이미 마감했으면 그대로 200이다. 마감한 글은 모집 중 목록에서 빠진다.""",
            operationId = "close_partner_recruitment_v2_community_posts__post_id__recruitment_close_post",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponse(
            responseCode = "200",
            description = "Successful Response",
            content = @Content(schema = @Schema(implementation = PartnerRecruitmentPayload.class)))
    @PostMapping("/posts/{post_id}/recruitment/close")
    PartnerRecruitmentPayload closePartnerRecruitment(
            @PathVariable("post_id") UUID postId, HttpServletRequest request) {
        return recruitmentPayload(recruitments.close(postId, viewerId(request)));
    }

    @Operation(
            summary = "Create Post",
            operationId = "create_post_v2_community_posts_post",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Replay",
                content = @Content(schema = @Schema(implementation = PostPayload.class))),
        @ApiResponse(
                responseCode = "201",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = PostPayload.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @PostMapping(value = "/posts", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PostPayload> createPost(
            @Valid @RequestBody PostWriteRequest body,
            HttpServletRequest request) {
        UUID authorId = viewerId(request);
        String title = optionalTitle(body.title());
        String postBody = trimmed("body", body.body());
        Written<CommunityPost> written = community.createPost(
                authorId,
                new CommunityRepository.NewPost(
                        body.categorySlug(),
                        title,
                        postBody,
                        body.anonymous(),
                        body.imageIds() == null ? List.of() : body.imageIds(),
                        body.challengeId()),
                body.requestId());
        return written(written, postPayload(written.value()));
    }

    @Operation(
            summary = "Get Post",
            operationId = "get_post_v2_community_posts__post_id__get",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = PostPayload.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @GetMapping("/posts/{post_id}")
    PostPayload getPost(
            @PathVariable("post_id") UUID postId,
            HttpServletRequest request) {
        return postPayload(community.view(postId, viewerId(request)));
    }

    @Operation(
            summary = "Update Post",
            operationId = "update_post_v2_community_posts__post_id__patch",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = PostPayload.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @PatchMapping(value = "/posts/{post_id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    PostPayload updatePost(
            @PathVariable("post_id") UUID postId,
            @Valid @RequestBody PostUpdateRequest body,
            HttpServletRequest request) {
        UUID authorId = viewerId(request);
        return postPayload(community.updatePost(
                postId,
                authorId,
                optionalTitle(body.title()),
                trimmed("body", body.body()),
                body.imageIds()));
    }

    @Operation(
            summary = "Delete Post",
            operationId = "delete_post_v2_community_posts__post_id__delete",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Successful Response"),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @DeleteMapping("/posts/{post_id}")
    ResponseEntity<Void> deletePost(
            @PathVariable("post_id") UUID postId,
            HttpServletRequest request) {
        community.deletePost(postId, viewerId(request));
        return ResponseEntity.noContent().build();
    }

    @Operation(
            summary = "Like Post",
            operationId = "like_post_v2_community_posts__post_id__likes_post",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = LikeResponse.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @PostMapping("/posts/{post_id}/likes")
    LikeResponse likePost(
            @PathVariable("post_id") UUID postId,
            HttpServletRequest request) {
        return new LikeResponse(community.likePost(postId, viewerId(request)), true);
    }

    @Operation(
            summary = "Unlike Post",
            operationId = "unlike_post_v2_community_posts__post_id__likes_delete",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = LikeResponse.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @DeleteMapping("/posts/{post_id}/likes")
    LikeResponse unlikePost(
            @PathVariable("post_id") UUID postId,
            HttpServletRequest request) {
        return new LikeResponse(community.unlikePost(postId, viewerId(request)), false);
    }

    @Operation(
            summary = "List Comments",
            operationId = "list_comments_v2_community_posts__post_id__comments_get",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = CommentListResponse.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @GetMapping("/posts/{post_id}/comments")
    CommentListResponse listComments(
            @PathVariable("post_id") UUID postId,
            @Parameter(schema = @Schema(nullable = true))
            @RequestParam(required = false) String cursor,
            // type 을 적지 않으면 @Schema 가 파라미터 타입을 덮어써 string 으로 문서화된다.
            @Parameter(schema = @Schema(
                    type = "integer",
                    nullable = true,
                    minimum = "1",
                    maximum = "50",
                    exclusiveMinimum = false,
                    exclusiveMaximum = false))
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        UUID viewerId = viewerId(request);
        validateLimit(limit);
        Page<CommunityComment> page = community.listComments(postId, viewerId, cursor, limit);
        return new CommentListResponse(
                page.items().stream().map(CommunityController::commentPayload).toList(),
                page.nextCursor());
    }

    @Operation(
            summary = "Create Comment",
            operationId = "create_comment_v2_community_posts__post_id__comments_post",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Replay",
                content = @Content(schema = @Schema(implementation = CommentPayload.class))),
        @ApiResponse(
                responseCode = "201",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = CommentPayload.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @PostMapping(value = "/posts/{post_id}/comments", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CommentPayload> createComment(
            @PathVariable("post_id") UUID postId,
            @Valid @RequestBody CommentWriteRequest body,
            HttpServletRequest request) {
        Written<CommunityComment> written = community.createComment(
                postId,
                viewerId(request),
                trimmed("body", body.body()),
                body.anonymous(),
                body.parentCommentId(),
                body.requestId());
        return written(written, commentPayload(written.value()));
    }

    @Operation(
            summary = "Delete Comment",
            operationId = "delete_comment_v2_community_comments__comment_id__delete",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Successful Response"),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @DeleteMapping("/comments/{comment_id}")
    ResponseEntity<Void> deleteComment(
            @PathVariable("comment_id") UUID commentId,
            HttpServletRequest request) {
        community.deleteComment(commentId, viewerId(request));
        return ResponseEntity.noContent().build();
    }

    @Operation(
            summary = "Create Report",
            operationId = "create_report_v2_community_reports_post",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Successful Response"),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @PostMapping(value = "/reports", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> createReport(
            @Valid @RequestBody ReportRequest body,
            HttpServletRequest request) {
        validateEnum("target_type", body.targetType(), REPORT_TARGETS, "'post' or 'comment'");
        validateEnum("reason", body.reason(), REPORT_REASONS, REPORT_REASONS_EXPECTED);
        community.createReport(
                viewerId(request),
                body.targetType(),
                body.targetId(),
                body.reason(),
                body.detail());
        return ResponseEntity.noContent().build();
    }

    @Operation(
            summary = "Block User",
            operationId = "block_user_v2_community_blocks_post",
            tags = "v2-community",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Successful Response"),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @PostMapping(value = "/blocks", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> blockUser(
            @Valid @RequestBody BlockRequest body,
            HttpServletRequest request) {
        community.blockUser(viewerId(request), body.userId());
        return ResponseEntity.noContent().build();
    }

    /**
     * 게시판은 회원 전용이다. 읽기도 로그인이 필요하고(인증이 선택이던 옛 규칙은 0.1.0 에서 없앴다),
     * 게이트(동의·프로필)를 지난 회원만 된다. 게스트는 게이트가 403 {@code member_only} 로 막는다 — 게시판은 어느
     * {@code GuestFeature} 에도 들지 않는다.
     */
    private UUID viewerId(HttpServletRequest request) {
        return auth.gatedUser(request).id();
    }

    /** 새로 썼으면 201, 재전송이면 처음 쓴 것을 200 으로. */
    private static <T> ResponseEntity<T> written(Written<?> written, T payload) {
        return ResponseEntity.status(written.created() ? 201 : 200).body(payload);
    }

    private PostPayload postPayload(CommunityPost post) {
        List<UUID> id = List.of(post.id());
        return postPayload(post, recruitments.find(id), feedback.shareStatuses(id));
    }

    private static PartnerRecruitmentPayload recruitmentPayload(PartnerRecruitment recruitment) {
        return new PartnerRecruitmentPayload(
                recruitment.roles(),
                recruitment.timeSlots(),
                recruitment.practiceMode(),
                recruitment.status(),
                recruitment.closedAt());
    }

    private PostPayload postPayload(
            CommunityPost post, Map<UUID, PartnerRecruitment> recruitment, Map<UUID, String> shares) {
        PartnerRecruitment partner = recruitment.get(post.id());
        String share = shares.get(post.id());
        AuthorPayload author = post.anonymous()
                ? new AuthorPayload(null, null, "익명")
                : new AuthorPayload(post.authorId(), post.authorNickname(), null);
        return new PostPayload(
                post.id(),
                post.anonymous(),
                post.categorySlug(),
                post.categoryName(),
                author,
                post.authorName(),
                post.status(),
                post.title(),
                post.body(),
                post.likeCount(),
                post.commentCount(),
                post.viewCount(),
                post.likedByMe(),
                post.mine(),
                post.mine(),
                post.images().stream()
                        // 옛 키에는 올린 사람의 id 가 있다. 새 키로 옮길 때까지 익명 글의 사진은 글쓴이에게만 보낸다.
                        .filter(image -> !post.anonymous() || post.mine() || !CommunityImageKeys.namesUploader(image.objectKey()))
                        .map(image -> new PostImagePayload(image.id(), images.viewUrl(image.objectKey())))
                        .toList(),
                post.createdAt(),
                post.updatedAt(),
                share == null ? null : new FeedbackRequestPayload(share),
                post.challenge() == null
                        ? null
                        : new ChallengeLinePayload(
                                post.challenge().id(), post.challenge().line(), post.challenge().work(),
                                post.challenge().character()),
                partner == null ? null : recruitmentPayload(partner));
    }

    private static CommentPayload commentPayload(CommunityComment comment) {
        AuthorPayload author = comment.placeholder()
                ? new AuthorPayload(null, null, null)
                : comment.anonymous()
                        ? new AuthorPayload(null, null, comment.alias())
                        : new AuthorPayload(comment.authorId(), comment.authorNickname(), null);
        return new CommentPayload(
                comment.id(),
                comment.postId(),
                comment.anonymous(),
                author,
                comment.authorName(),
                comment.status(),
                comment.body(),
                comment.mine(),
                comment.mine(),
                comment.createdAt(),
                comment.updatedAt(),
                comment.parentCommentId(),
                comment.placeholder());
    }

    /** 제목은 선택이다(SOMA-1306). 없거나 공백뿐이면 빈 문자열로 저장해 제목 칸의 NOT NULL 과 옛 앱(title 을 문자열로 읽음)을 지킨다. */
    private static String optionalTitle(String raw) {
        String stripped = PythonText.strip(raw);
        return stripped == null ? "" : stripped;
    }

    private static String trimmed(String field, String raw) {
        // String.strip() 은 NBSP 를 공백으로 보지 않아 파이썬과 갈린다 — PythonText 참조.
        String trimmed = PythonText.strip(raw);
        if (trimmed == null || trimmed.isEmpty()) {
            throw ApiValidationException.valueError(
                    List.of("body", field),
                    "Value error, " + field + " must not be blank",
                    raw);
        }
        return trimmed;
    }

    private static void validateLimit(Integer limit) {
        if (limit == null) {
            return;
        }
        if (limit < 1) {
            throw validationError(
                    "greater_than_equal",
                    List.of("query", "limit"),
                    "Input should be greater than or equal to 1",
                    limit,
                    Map.of("ge", 1));
        }
        if (limit > 50) {
            throw validationError(
                    "less_than_equal",
                    List.of("query", "limit"),
                    "Input should be less than or equal to 50",
                    limit,
                    Map.of("le", 50));
        }
    }

    private static void validateEnum(
            String field,
            String value,
            Set<String> allowed,
            String expected) {
        if (allowed.contains(value)) {
            return;
        }
        throw validationError(
                "literal_error",
                List.of("body", field),
                "Input should be " + expected,
                value,
                Map.of("expected", expected));
    }

    private static ApiValidationException validationError(
            String type,
            List<Object> location,
            String message,
            Object input,
            Map<String, Object> context) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("type", type);
        error.put("loc", location);
        error.put("msg", message);
        error.put("input", input);
        error.put("ctx", context);
        return new ApiValidationException(List.of(error));
    }
}
