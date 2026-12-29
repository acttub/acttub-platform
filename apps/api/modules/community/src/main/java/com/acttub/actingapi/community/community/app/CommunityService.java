package com.acttub.actingapi.community.community.app;

import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.community.challenge.app.UserBlocking;
import com.acttub.actingapi.community.challenge.app.UserBlocking.Counterpart;
import com.acttub.actingapi.community.community.app.CommunityRepository.NewPost;
import com.acttub.actingapi.community.community.app.CommunityRepository.WriteRequest;
import com.acttub.actingapi.community.community.domain.CommunityCategory;
import com.acttub.actingapi.community.community.domain.CommunityComment;
import com.acttub.actingapi.community.community.domain.CommunityPost;
import com.acttub.actingapi.community.community.domain.ContactInfo;
import com.acttub.actingapi.platform.text.InputCharset;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.stereotype.Service;

/**
 * 커뮤니티의 규칙. SQL 도 HTTP 요청도 모르며, 요청 하나가 무엇을 확인하고 무엇을 남기는지만 안다.
 *
 * <p>없음·충돌을 {@link ApiException} 으로 던진다. 배관(web)의 타입이지만 다른 feature 의 것이
 * 아니므로 도메인 사이의 결합은 아니다 — 이 예외를 상태코드와 본문으로 옮기는 일은
 * {@code platform/web/ApiErrorAdvice} 하나가 맡고 있고, 그 형태가 곧 계약이다.
 *
 * <p><b>저장소 예외를 오류 코드로 옮기는 자리가 여기다.</b> 같은 {@link CommunityContentNotFound}
 * 가 메서드마다 다른 코드가 되는데, 부르는 자리에서 없을 수 있는 것이 하나로 정해지기 때문이다 —
 * 글을 쓸 때 없을 수 있는 것은 분류뿐이고, 신고할 때 없을 수 있는 것은 신고 대상뿐이다.
 */
@Service
public class CommunityService {

    private final CommunityRepository community;
    private final CommunityWrites writes;
    private final CommunityImageService images;
    private final CommunityReportNotifier reportNotifier;
    private final UserBlocking blocking;
    private final Clock clock;

    public CommunityService(
            CommunityRepository community, CommunityWrites writes, CommunityImageService images,
            CommunityReportNotifier reportNotifier, UserBlocking blocking, Clock clock) {
        this.community = community;
        this.writes = writes;
        this.images = images;
        this.blocking = blocking;
        this.clock = clock;
        this.reportNotifier = reportNotifier == null ? CommunityReportNotifier.NONE : reportNotifier;
    }

    public List<CommunityCategory> listCategories() {
        return community.listCategories();
    }

    /**
     * @param challengeId 이 공개 챌린지(대사)에 묶인 글만. 챌린지가 공개 상태가 아니면 비어 있다(SOMA-1308)
     * @param recruitingOnly 참이면 모집 중인 연습 파트너 모집 글만
     */
    public Page<CommunityPost> listPosts(
            UUID viewerId, String categorySlug, UUID challengeId, String cursor, Integer limit,
            boolean recruitingOnly) {
        try {
            return community.listPosts(viewerId, categorySlug, challengeId, cursor, limit, recruitingOnly);
        } catch (InvalidCursor exception) {
            throw new ApiException(400, "invalid_cursor", exception);
        }
    }

    /**
     * 글 하나를 읽고, 남의 글이면 조회수를 올린다.
     *
     * <p>🔥 <b>돌려주는 것은 조회수가 오르기 전의 글이다. 순서가 계약이다</b> — 파이썬도 응답을
     * 만든 뒤에 올리므로, 방금 연 사람에게는 아직 오르지 않은 수가 보인다. 증가를 먼저 하거나
     * 증가 후 다시 읽으면 응답 바이트가 달라진다.
     */
    public CommunityPost view(UUID postId, UUID viewerId) {
        CommunityPost post = getPost(postId, viewerId);
        if (post.countsAsView()) {
            community.incrementViewCount(postId);
        }
        return post;
    }

    /**
     * 일반 글을 쓴다. 같은 {@code requestId} 의 재전송은 사진·연락처 같은 다른 판정보다 먼저 처음 글을 돌려준다.
     *
     * @param post {@code challengeId} 의 챌린지(대사별 이야기, SOMA-1308)가 없거나 공개가 아니면 404 {@code challenge_not_found}
     * @param requestId 앱이 만든 요청 id. 옛 앱은 보내지 않는다({@code null})
     */
    public Written<CommunityPost> createPost(UUID authorId, NewPost post, UUID requestId) {
        return writes.post(authorId, requestId,
                Arrays.asList("post", post.categorySlug(), post.title(), post.body(), post.anonymous(), post.imageIds(),
                        post.challengeId()),
                request -> insertPost(authorId, post, request));
    }

    /** 재전송을 가르지 않고 새 글을 쓴다. 피드백 요청({@link FeedbackRequestService})이 영상 연결과 한 트랜잭션에서 부른다. */
    CommunityPost insertPost(UUID authorId, NewPost post, WriteRequest request) {
        rejectContactInfo(post.title(), post.body());
        InputCharset.require(post.title(), post.body());
        images.requireAttachable(authorId, post.imageIds());
        try {
            return community.createPost(authorId, post, request);
        } catch (ChallengeNotFound exception) {
            throw new ApiException(404, "challenge_not_found", exception);
        } catch (CommunityContentNotFound exception) {
            throw new ApiException(404, "category_not_found", exception);
        } catch (InvalidImage exception) {
            throw CommunityImageService.invalidImage();
        }
    }

    /** @param imageIds {@code null} 이면 사진은 그대로, 아니면 이 목록으로 바꾼다 */
    public CommunityPost updatePost(UUID postId, UUID authorId, String title, String body, List<UUID> imageIds) {
        rejectContactInfo(title, body);
        InputCharset.require(title, body);
        if (imageIds != null) {
            images.requireAttachable(authorId, imageIds);
        }
        CommunityRepository.PostWrite written;
        try {
            written = community.updatePost(postId, authorId, title, body, imageIds);
        } catch (CommunityContentNotFound exception) {
            throw postNotFound(exception);
        } catch (NotAuthor exception) {
            throw notAuthor(exception);
        } catch (InvalidImage exception) {
            throw CommunityImageService.invalidImage();
        }
        images.attemptCleanup(written.cleanupOperationIds());
        return written.post();
    }

    /** 글을 지우고 붙은 사진의 객체를 지운다(장부가 커밋과 함께 남아 실패해도 다시 한다). */
    public void deletePost(UUID postId, UUID authorId) {
        List<UUID> cleanups;
        try {
            cleanups = community.deletePost(postId, authorId);
        } catch (CommunityContentNotFound exception) {
            throw postNotFound(exception);
        } catch (NotAuthor exception) {
            throw notAuthor(exception);
        }
        images.attemptCleanup(cleanups);
    }

    public int likePost(UUID postId, UUID userId) {
        try {
            return community.likePost(postId, userId);
        } catch (CommunityContentNotFound exception) {
            throw postNotFound(exception);
        }
    }

    public int unlikePost(UUID postId, UUID userId) {
        try {
            return community.unlikePost(postId, userId);
        } catch (CommunityContentNotFound exception) {
            throw postNotFound(exception);
        }
    }

    public Page<CommunityComment> listComments(
            UUID postId, UUID viewerId, String cursor, Integer limit) {
        try {
            return community.listComments(postId, viewerId, cursor, limit);
        } catch (CommunityContentNotFound exception) {
            throw postNotFound(exception);
        } catch (InvalidCursor exception) {
            throw new ApiException(400, "invalid_cursor", exception);
        }
    }

    /** 댓글을 쓴다. 같은 {@code requestId} 의 재전송은 처음 댓글을 돌려주고 알림을 다시 보내지 않는다. */
    public Written<CommunityComment> createComment(
            UUID postId, UUID authorId, String body, boolean anonymous, UUID parentCommentId, UUID requestId) {
        return writes.comment(authorId, requestId, Arrays.asList(postId, body, anonymous, parentCommentId),
                request -> insertComment(postId, authorId, body, anonymous, parentCommentId, request));
    }

    private CommunityComment insertComment(
            UUID postId, UUID authorId, String body, boolean anonymous, UUID parentCommentId, WriteRequest request) {
        rejectContactInfo(null, body);
        InputCharset.require(body);
        try {
            return community.createComment(postId, authorId, body, anonymous, parentCommentId, request);
        } catch (ParentCommentNotFound exception) {
            throw commentNotFound(exception);
        } catch (CommunityContentNotFound exception) {
            throw postNotFound(exception);
        }
    }

    public void deleteComment(UUID commentId, UUID authorId) {
        try {
            community.deleteComment(commentId, authorId);
        } catch (CommunityContentNotFound exception) {
            throw commentNotFound(exception);
        } catch (NotAuthor exception) {
            throw notAuthor(exception);
        }
    }

    public void createReport(
            UUID reporterId, String targetType, UUID targetId, String reason, String detail) {
        InputCharset.require(detail);
        try {
            community.createReport(reporterId, targetType, targetId, reason, detail);
        } catch (CommunityContentNotFound exception) {
            throw new ApiException(404, "target_not_found", exception);
        } catch (ReportingOwnContent exception) {
            throw new ApiException(400, "cannot_report_own", exception);
        } catch (DuplicateReport exception) {
            throw new ApiException(409, "already_reported", exception);
        }
        // 저장소가 커밋한 뒤 팀에 알린다(SOMA-1042). 같은 대상 재신고는 위에서 409 로 끝나 여기 오지 않는다.
        reportNotifier.filed(new CommunityReportNotifier.Notice(targetType, targetId, reason, detail));
    }

    /**
     * 차단한다. 챌린지와 같은 목록에 같은 길({@link UserBlocking})로 넣고, 상대가 없으면 그 길이 404 {@code user_not_found} 로
     * 답한다. 챌린지의 차단과 달리 탈퇴한 사람도 차단된다.
     *
     * <p>자기 자신인지를 <b>상대가 실재하는지보다 먼저</b> 본다. 순서를 뒤집으면 자기 id 로 부른
     * 요청이 400 이 아니라 200 쪽으로 새어 나간다 — 자기 자신은 늘 실재하기 때문이다.
     */
    public void blockUser(UUID blockerId, UUID blockedId) {
        if (blockerId.equals(blockedId)) {
            throw new ApiException(400, "cannot_block_self");
        }
        blocking.block(blockerId, blockedId, Counterpart.WITHDRAWN_TOO, clock.instant());
    }

    /**
     * 1:1 메시지 대화방 머리에 적을 시작 글(SOMA-1039). 보는 사람에게 지금 보이는 글만 준다 — 지워졌거나 가려졌거나 차단으로
     * 보이지 않으면 비어 있다. 조회수는 올리지 않는다.
     */
    public Optional<PostHeadline> postHeadline(UUID postId, UUID viewerId) {
        try {
            CommunityPost post = community.getPost(postId, viewerId);
            return Optional.of(new PostHeadline(post.id(), post.title().isBlank() ? firstLine(post.body()) : post.title()));
        } catch (CommunityContentNotFound exception) {
            return Optional.empty();
        }
    }

    /**
     * 그 글이 그 사람과 이어진 글인가 — 실명으로 썼거나 지금 보이는 실명 댓글을 달았다. 1:1 메시지가 시작 글을 붙일지 볼 때 쓴다.
     * 익명으로 쓴 것은 무관한 글과 같게 답한다 — 답이 익명 글쓴이를 알려 주지 않게 한다.
     */
    public boolean writtenOpenlyBy(UUID postId, UUID personId) {
        return community.writtenOpenlyBy(postId, personId);
    }

    /**
     * 0.1.0 전 게시판 차단({@code community_blocks})이 두 사람 사이에 어느 쪽으로든 있는가. 1:1 메시지는 이 옛 차단도
     * 사람 차단({@code user_blocks})처럼 막는다(SOMA-1039).
     */
    public boolean legacyBlockedEitherWay(UUID first, UUID second) {
        return community.legacyBlockedEitherWay(first, second);
    }

    /**
     * 1:1 메시지 대화를 신고한다(SOMA-1039). 게시판 신고 표에 {@code conversation} 대상으로 남기고 커밋 뒤 팀에 알린다. 참여자인지는
     * 부르는 쪽(message)이 이미 확인했다. 같은 대화를 다시 신고하면 409 {@code already_reported}.
     */
    public void fileConversationReport(UUID reporterId, UUID conversationId, String reason, String detail) {
        try {
            community.createConversationReport(reporterId, conversationId, reason, detail);
        } catch (DuplicateReport exception) {
            throw new ApiException(409, "already_reported", exception);
        }
        reportNotifier.filed(new CommunityReportNotifier.Notice("conversation", conversationId, reason, detail));
    }

    /** 제목 없는 글(SOMA-1306)의 대화방 머리 — 본문 첫 줄. */
    private static String firstLine(String body) {
        return body.strip().lines().findFirst().orElse("").strip();
    }

    /** 대화방 머리의 한 줄. */
    public record PostHeadline(UUID id, String title) {
    }

    /** 보는 사람에게 보이는 글 하나(조회수는 올리지 않는다). 없거나 가려졌거나 글쓴이를 차단했으면 404 post_not_found. */
    public CommunityPost visiblePost(UUID postId, UUID viewerId) {
        return getPost(postId, viewerId);
    }

    private CommunityPost getPost(UUID postId, UUID viewerId) {
        try {
            return community.getPost(postId, viewerId);
        } catch (CommunityContentNotFound exception) {
            throw postNotFound(exception);
        }
    }

    /**
     * 글·댓글에 연락처가 있으면 422 {@code community_contact_info}. 무엇이 연락처인지는 {@link ContactInfo} 가 안다.
     *
     * <p>있는지·내 것인지보다 <b>먼저</b> 본다. 본문만 보고 정해지는 거절이라 DB 를 열 까닭이 없고, 없는 글을 고치려는
     * 요청이라도 연락처를 담았으면 같은 답을 받는다.
     */
    private static void rejectContactInfo(String title, String body) {
        if (ContactInfo.contains(title) || ContactInfo.contains(body)) {
            throw new ApiException(422, "community_contact_info");
        }
    }

    private static ApiException postNotFound(Throwable cause) {
        return new ApiException(404, "post_not_found", cause);
    }

    private static ApiException commentNotFound(Throwable cause) {
        return new ApiException(404, "comment_not_found", cause);
    }

    private static ApiException notAuthor(Throwable cause) {
        return new ApiException(403, "not_author", cause);
    }
}
