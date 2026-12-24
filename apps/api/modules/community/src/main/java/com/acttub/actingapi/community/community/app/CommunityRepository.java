package com.acttub.actingapi.community.community.app;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.community.community.domain.CommunityCategory;
import com.acttub.actingapi.community.community.domain.CommunityComment;
import com.acttub.actingapi.community.community.domain.CommunityPost;

/**
 * community 가 저장소에 요구하는 것. 구현은 {@code adapter/db/PostgresCommunityRepository} 하나뿐
 * 이지만, 선언이 이쪽에 있어야 규칙이 저장 방식을 모른 채로 설 수 있다.
 *
 * <p><b>없음과 소유권 판정이 여기 있다.</b> practice 의 포트가 {@code null} 로 없음을 알리는 것과
 * 다른데, 이쪽은 한 연산 안에서 갈릴 것이 둘 이상이고(없다 / 내 것이 아니다) 그 판정이 같은
 * 트랜잭션·같은 잠금 안에서 일어나야 하기 때문이다. 뜻을 오류 코드로 옮기는 일은
 * {@link CommunityService} 가 한다.
 *
 * <p><b>보는 사람이 인자로 따라다닌다.</b> 차단은 조회하는 쪽의 상태이므로 같은 글이라도 누가
 * 보느냐에 따라 보이고 안 보인다 — 조건은 SQL 의 {@code WHERE} 에 들어간다.
 */
public interface CommunityRepository {

    List<CommunityCategory> listCategories();

    /**
     * @throws InvalidCursor 커서가 우리가 발급한 형태가 아닐 때
     */
    default Page<CommunityPost> listPosts(UUID viewerId, String categorySlug, String cursor, Integer limit) {
        return listPosts(viewerId, categorySlug, null, cursor, limit, false);
    }

    /**
     * 최신순 목록. 거르는 조건은 모두 함께 걸린다.
     *
     * @param challengeId 이 챌린지(대사)에 묶인 글만. 챌린지가 공개 상태가 아니면 비어 있다. {@code null} 이면 거르지 않는다
     * @param recruitingOnly 참이면 모집 중인 연습 파트너 모집 글만(SOMA-1309). 마감한 글·일반 글은 빠진다
     * @throws InvalidCursor 커서가 우리가 발급한 형태가 아닐 때
     */
    Page<CommunityPost> listPosts(
            UUID viewerId, String categorySlug, UUID challengeId, String cursor, Integer limit,
            boolean recruitingOnly);

    /**
     * @throws CommunityContentNotFound 글이 없거나, 보는 사람이 글쓴이를 차단했을 때
     */
    CommunityPost getPost(UUID postId, UUID viewerId);

    /**
     * @throws CommunityContentNotFound 분류가 없거나 비활성일 때
     */
    /**
     * @param imageIds 붙일 사진(보여 줄 순서). 모두 이 사람이 올렸고 올라왔고 아직 어느 글에도 붙지 않아야 한다
     * @throws InvalidImage 아니면
     */
    default CommunityPost createPost(
            UUID authorId, String categorySlug, String title, String body, boolean anonymous, List<UUID> imageIds) {
        return createPost(authorId, categorySlug, title, body, anonymous, imageIds, null);
    }

    /**
     * @param challengeId 글을 묶을 공개 챌린지(없으면 {@code null})
     * @throws ChallengeNotFound 챌린지가 없거나 공개 상태가 아닐 때
     */
    CommunityPost createPost(
            UUID authorId, String categorySlug, String title, String body, boolean anonymous, List<UUID> imageIds,
            UUID challengeId);

    /**
     * @throws CommunityContentNotFound 글이 없을 때
     * @throws NotAuthor 남의 글일 때
     */
    /**
     * @param imageIds {@code null} 이면 사진은 그대로, 아니면 이 목록으로 바꾼다(빠진 사진은 떼고 객체 삭제를 장부에 올린다)
     * @throws InvalidImage 새로 붙일 사진이 이 사람의 것이 아니거나 다른 글에 붙어 있거나 아직 올라오지 않았으면
     */
    PostWrite updatePost(UUID postId, UUID authorId, String title, String body, List<UUID> imageIds);

    /**
     * @throws CommunityContentNotFound 글이 없을 때
     * @throws NotAuthor 남의 글일 때
     */
    /** @return 붙어 있던 사진의 객체 삭제를 올린 장부 id(없으면 빈 목록) */
    List<UUID> deletePost(UUID postId, UUID authorId);

    /** 조회수를 하나 올린다. 없는 글이면 아무 일도 일어나지 않는다. */
    void incrementViewCount(UUID postId);

    /**
     * 좋아요를 남기고 <b>다시 세어</b> 그 수를 돌려준다. 이미 눌렀으면 수만 돌아온다.
     *
     * @throws CommunityContentNotFound 글이 없을 때
     */
    int likePost(UUID postId, UUID userId);

    /**
     * @throws CommunityContentNotFound 글이 없을 때
     */
    int unlikePost(UUID postId, UUID userId);

    /**
     * <b>글을 먼저 찾고 커서를 나중에 읽는다.</b> 순서가 뒤집히면 "없는 글 + 깨진 커서" 가 404 가
     * 아니라 400 이 되어 파이썬과 갈린다.
     *
     * @throws CommunityContentNotFound 글이 없거나, 보는 사람이 글쓴이를 차단했을 때
     * @throws InvalidCursor 커서가 우리가 발급한 형태가 아닐 때
     */
    Page<CommunityComment> listComments(UUID postId, UUID viewerId, String cursor, Integer limit);

    /**
     * @param parentCommentId 답하려는 댓글. {@code null} 이면 일반 댓글이다. 답글에 답하면 그 답글의 상위 댓글 아래에 붙는다(한 단계)
     * @throws CommunityContentNotFound 글이 없을 때
     * @throws ParentCommentNotFound 상위 댓글이 없거나 이 글의 것이 아니거나 지워졌거나 가려졌을 때
     */
    CommunityComment createComment(
            UUID postId, UUID authorId, String body, boolean anonymous, UUID parentCommentId);

    /**
     * @throws CommunityContentNotFound 댓글이 없거나 이미 지워졌을 때
     * @throws NotAuthor 남의 댓글일 때
     */
    void deleteComment(UUID commentId, UUID authorId);

    /**
     * @throws CommunityContentNotFound 신고 대상이 없거나 이미 지워졌을 때
     * @throws ReportingOwnContent 자기가 쓴 것을 신고했을 때
     * @throws DuplicateReport 같은 대상을 이미 신고했을 때
     */
    void createReport(
            UUID reporterId, String targetType, UUID targetId, String reason, String detail);

    /** 0.1.0 전 게시판 차단이 두 사람 사이에 어느 쪽으로든 있는가. */
    boolean legacyBlockedEitherWay(UUID first, UUID second);

    /**
     * 1:1 메시지 대화의 신고를 남긴다(대상 {@code conversation}). 대화는 게시판 표가 아니라 있는지·참여자인지는 부르는 쪽이 봤다.
     * 신고가 셋 모여도 가리지 않는다 — 두 사람만 보는 대화라 신고할 수 있는 사람이 하나다.
     *
     * @throws DuplicateReport 같은 대화를 이미 신고했을 때
     */
    void createConversationReport(UUID reporterId, UUID conversationId, String reason, String detail);

    /** 고친 글과, 뗀 사진의 객체 삭제를 올린 장부 id. */
    record PostWrite(CommunityPost post, List<UUID> cleanupOperationIds) {
    }
}
