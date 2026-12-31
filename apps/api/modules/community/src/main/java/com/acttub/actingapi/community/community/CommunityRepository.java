package com.acttub.actingapi.community.community;

import static com.acttub.actingapi.platform.persistence.NativeTuples.list;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountFacts;
import com.acttub.actingapi.community.challenge.CommunityActivityNotifier;
import com.acttub.actingapi.community.challenge.PublicChallengeLines;
import com.acttub.actingapi.platform.schema.ContentStatus;
import com.acttub.actingapi.platform.schema.ReportReason;
import com.acttub.actingapi.platform.schema.ReportStatus;
import com.acttub.actingapi.platform.schema.ReportTargetType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.Tuple;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Community 포트를 Spring Data JPA로 구현한다.
 *
 * <p><b>트랜잭션 경계가 이 클래스 안에 있다.</b> 없음·소유권 판정과 그에 따른 쓰기가 한 트랜잭션·
 * 한 잠금 안에서 끝나야 하므로, 서비스가 조회와 쓰기를 따로 부르는 형태로 가르지 않았다.
 * 수를 바꾸는 갱신은 한 문장이고, {@code RETURNING} 이 있던 자리는 같은 트랜잭션에서 다시 읽는다.
 *
 * <p><b>native SQL 은 다른 기능의 표를 쓰는 문장만 남았다</b>(apps/api/CONTRACT.md §5-9, {@code native-sql-files.txt} 의
 * 남김 줄). 글·댓글 조회는 작성자 이름과 탈퇴 여부(auth 의 {@code users}, profile 의 {@code user_profiles})와
 * 차단(challenge 의 {@code user_blocks})을 한 문장에서 조인한다.
 */
@Repository
class CommunityRepository {
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 50;
    /** 이만큼의 서로 다른 사람이 처리 전 신고를 내면 대상을 가린다. */
    static final int AUTO_HIDE_REPORTERS = 3;
    /** 남에게는 보이는 글만, 본인에게는 가려진 자기 글까지. {@code :viewerId} 가 늘 있다(회원 전용). */
    private static final String SHOWN_POST =
            "(p.status = 'visible' OR (p.status = 'hidden' AND p.author_id = CAST(:viewerId AS uuid)))";
    private final CommunityCategoryJpaRepository categories;
    private final CommunityPostJpaRepository posts;
    private final CommunityCommentJpaRepository comments;
    private final CommunityAnonymousAliasJpaRepository anonymousAliases;
    private final CommunityPostLikeJpaRepository likes;
    private final CommunityReportJpaRepository reports;
    private final CommunityPostImageJpaRepository images;
    private final EntityManager entityManager;
    private final TransactionTemplate transaction;
    private final AnonymousAliasAllocator aliases;
    private final CommunityImageCleanup imageCleanup;
    private final Clock clock;
    private final PublicChallengeLines challengeLines;
    private final CommunityActivityNotifier notifier;
    private final AccountFacts accounts;

    CommunityRepository(
            CommunityCategoryJpaRepository categories,
            CommunityPostJpaRepository posts,
            CommunityCommentJpaRepository comments,
            CommunityAnonymousAliasJpaRepository anonymousAliases,
            CommunityPostLikeJpaRepository likes,
            CommunityReportJpaRepository reports,
            CommunityPostImageJpaRepository images,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager,
            AnonymousAliasAllocator aliases,
            CommunityImageCleanup imageCleanup,
            Clock clock,
            PublicChallengeLines challengeLines,
            CommunityActivityNotifier notifier,
            AccountFacts accounts) {
        this.accounts = accounts;
        this.challengeLines = challengeLines;
        this.notifier = notifier;
        this.categories = categories;
        this.posts = posts;
        this.comments = comments;
        this.anonymousAliases = anonymousAliases;
        this.likes = likes;
        this.reports = reports;
        this.images = images;
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
        this.aliases = aliases;
        this.imageCleanup = imageCleanup;
        this.clock = clock;
    }

    public List<CommunityCategory> listCategories() {
        return categories.findByActiveTrueOrderBySortOrderAscSlugAsc().stream()
                .map(category -> new CommunityCategory(
                        category.slug,
                        category.name,
                        category.description))
                .toList();
    }

    public Page<CommunityPost> listPosts(
            UUID viewerId, String categorySlug, UUID challengeId, String cursor, Integer limit,
            boolean recruitingOnly) {
        int size = clampLimit(limit);
        if (challengeId != null && !publicChallengeExists(challengeId)) {
            // 공개 상태가 아닌 챌린지의 글은 나오지 않는다.
            return new Page<>(List.of(), null);
        }
        CommunityVisibilitySpecification.Fragment visibility =
                CommunityVisibilitySpecification.notBlocked("p", viewerId);
        Map<String, Object> parameters = new HashMap<>(visibility.parameters());
        parameters.put("viewerId", viewerId);
        parameters.put("fetchLimit", size + 1);

        StringBuilder where = new StringBuilder("""
                %s
                AND %s
                """.formatted(SHOWN_POST, visibility.sql()).strip());
        if (categorySlug != null) {
            where.append("\nAND category.slug = :categorySlug");
            parameters.put("categorySlug", categorySlug);
        }
        if (challengeId != null) {
            // 챌린지 id 로만 묶는다. 공개 상태인지는 위에서 challenge 의 Port 로 확인했다.
            where.append("\nAND p.challenge_id = :challengeId");
            parameters.put("challengeId", challengeId);
        }
        if (recruitingOnly) {
            where.append("""

                    AND EXISTS (SELECT 1 FROM community_partner_recruitments recruitment
                                WHERE recruitment.post_id = p.id AND recruitment.status = 'open')
                    """);
        }
        if (cursor != null) {
            CommunityCursor.Cursor decoded = decodeCursor(cursor);
            where.append("""

                    AND (p.created_at < :cursorCreatedAt
                         OR (p.created_at = :cursorCreatedAt AND p.id < :cursorId))
                    """);
            parameters.put("cursorCreatedAt", decoded.createdAt());
            parameters.put("cursorId", decoded.id());
        }

        List<CommunityPost> rows = list(tupleQuery(CommunityPostJpaRepository.POST_FOR_VIEWER + """
                WHERE %s
                ORDER BY p.created_at DESC, p.id DESC
                LIMIT :fetchLimit
                """.formatted(where), parameters)).stream()
                .map(row -> post(row, viewerId))
                .toList();

        boolean hasMore = rows.size() > size;
        List<CommunityPost> items = withChallenges(withImages(hasMore ? rows.subList(0, size) : rows));
        String nextCursor = hasMore && !items.isEmpty()
                ? CommunityCursor.encode(items.getLast().createdAt(), items.getLast().id())
                : null;
        return new Page<>(items, nextCursor);
    }

    public CommunityPost getPost(UUID postId, UUID viewerId) {
        return loadVisiblePost(postId, viewerId);
    }

    public CommunityPost createPost(UUID authorId, NewPost post, WriteRequest request) {
        return required(transaction.execute(status -> {
            UUID categoryId = categories.findBySlugAndActiveTrue(post.categorySlug())
                    .map(category -> category.getId())
                    .orElseThrow(CommunityContentNotFound::new);
            if (post.challengeId() != null && !publicChallengeExists(post.challengeId())) {
                throw new ChallengeNotFound();
            }
            UUID id = UUID.randomUUID();
            insertOnce(request, () -> posts.saveAndFlush(new CommunityPostEntity(
                    id,
                    categoryId,
                    authorId,
                    post.title(),
                    post.body(),
                    post.anonymous(),
                    post.challengeId(),
                    ContentStatus.VISIBLE,
                    request == null ? null : request.id(),
                    request == null ? null : request.fingerprint())));
            attachImages(id, authorId, post.imageIds());
            return justInserted(id, authorId);
        }));
    }

    public Optional<EarlierWrite> earlierPost(UUID authorId, UUID requestId) {
        return posts.findEarlier(authorId, requestId);
    }

    /**
     * 요청 id 가 있는 쓰기의 유일 색인 위반을 옮긴다. 미리 보고 막지 못한 겹친 재전송이 여기서 걸리고, 이 쓰기는 통째로
     * 되돌아간다. 요청 id 가 없으면 그 색인에 걸릴 수 없으므로 그대로 던진다.
     */
    private static void insertOnce(WriteRequest request, Runnable insert) {
        try {
            insert.run();
        } catch (DataIntegrityViolationException exception) {
            throw request == null ? exception : new DuplicateRequest(exception);
        }
    }

    /**
     * 방금 넣은 글을 응답에 실을 형태로 다시 읽는다.
     *
     * <p>🔥 <b>없으면 {@link CommunityContentNotFound}가 아니다.</b> 이 자리의 "없음"은 분류가
     * 없다는 뜻이 아니라 방금 넣은 행이 조회 조건에 안 걸린다는 뜻이고(작성자가 자기 자신을
     * 차단한 행이 남아 있으면 그렇게 된다), 서비스가 그것을 {@code category_not_found}로 옮기면
     * 멀쩡한 분류를 탓하게 된다. 종전에도 이 자리는 컨트롤러 catch를 비껴 500이었다.
     */
    private CommunityPost justInserted(UUID postId, UUID authorId) {
        try {
            return loadVisiblePost(postId, authorId);
        } catch (CommunityContentNotFound exception) {
            throw new IllegalStateException(
                    "community post is not visible right after insert", exception);
        }
    }

    public PostWrite updatePost(
            UUID postId, UUID authorId, String title, String body, List<UUID> imageIds) {
        return required(transaction.execute(status -> {
            // 사진을 바꾸면 행을 잠근다 — 같은 글을 고치는 두 요청이 서로의 순서를 덮지 않게.
            UUID owner = (imageIds == null
                    ? posts.authorWithStatus(postId, ContentStatus.VISIBLE)
                    : posts.lockAuthorWithStatus(postId, ContentStatus.VISIBLE))
                    .orElseThrow(CommunityContentNotFound::new);
            if (!owner.equals(authorId)) {
                requirePostNotBlocked(postId, authorId);
                throw new NotAuthor();
            }
            posts.updateContent(postId, title, body);
            List<UUID> cleanups = imageIds == null ? List.of() : replaceImages(postId, authorId, imageIds);
            return new PostWrite(loadVisiblePost(postId, authorId), cleanups);
        }));
    }

    public List<UUID> deletePost(UUID postId, UUID authorId) {
        return required(transaction.execute(status -> {
            UUID owner = posts.lockAuthorWithoutStatus(postId, ContentStatus.DELETED)
                    .orElseThrow(CommunityContentNotFound::new);
            if (!owner.equals(authorId)) {
                requirePostNotBlocked(postId, authorId);
                throw new NotAuthor();
            }
            posts.updateStatus(postId, ContentStatus.DELETED);
            return detachAll(postId, authorId);
        }));
    }

    /**
     * 새 글에 사진을 붙인다. 모두 이 사람이 올렸고 올라왔고 아직 어느 글에도 붙지 않아야 한다 — 아니면
     * {@link InvalidImage} 이고 글 쓰기 전체가 되돌아간다.
     */
    private void attachImages(UUID postId, UUID authorId, List<UUID> imageIds) {
        if (imageIds.isEmpty()) {
            return;
        }
        lockAttachable(postId, authorId, imageIds);
        order(postId, imageIds);
    }

    /**
     * 글의 사진을 이 목록으로 바꾼다. 빠진 사진은 행을 지우고 객체 삭제를 장부에 올린다.
     *
     * <p>순서를 다시 매기기 전에 남길 행을 잠깐 떼어 둔다 — {@code (post_id, sort_order)} 가 유일해서 자리를 맞바꾸는
     * 순서 변경이 한 행씩 고치는 도중에 부딪힌다.
     *
     * <p>뺄 행은 잠가 읽고 그 id 로 지운다. 앞서 잡은 글 행의 {@code FOR UPDATE} 가 이 글에 새로 붙는 행(FK 의
     * {@code FOR KEY SHARE})을 막아, 읽은 뒤에 조건에 드는 행이 없다.
     */
    private List<UUID> replaceImages(UUID postId, UUID authorId, List<UUID> imageIds) {
        lockAttachable(postId, authorId, imageIds);
        List<CommunityPostImageEntity> removed = remove(imageIds.isEmpty()
                ? images.lockAttachedTo(postId)
                : images.lockAttachedToExcept(postId, imageIds));
        images.detachAll(postId);
        order(postId, imageIds);
        return discard(authorId, removed);
    }

    /** 지운 글의 사진 행을 지우고 객체 삭제를 장부에 올린다. 글 행은 남는다(삭제 표시). */
    private List<UUID> detachAll(UUID postId, UUID authorId) {
        return discard(authorId, remove(images.lockAttachedTo(postId)));
    }

    /** 잠가 읽은 사진 행을 그 id 로 지운다. */
    private List<CommunityPostImageEntity> remove(List<CommunityPostImageEntity> locked) {
        if (!locked.isEmpty()) {
            images.deleteByIds(locked.stream().map(CommunityPostImageEntity::getId).toList());
        }
        return locked;
    }

    /** 지운 행의 객체 삭제를 장부에 올린다. */
    private List<UUID> discard(UUID authorId, List<CommunityPostImageEntity> removed) {
        if (removed.isEmpty()) {
            return List.of();
        }
        return imageCleanup.scheduleTwice(
                authorId,
                removed.stream().flatMap(row -> CommunityImageKeys.stored(row.objectKey).stream()).toList(),
                clock.instant(),
                removed.stream().map((CommunityPostImageEntity e) -> e.expiresAt).max(Instant::compareTo).orElseThrow());
    }

    /** 붙일 사진 행을 잠그고 붙일 수 있는지 본다. 이 글에 이미 붙은 것은 된다(고치기에서 남기는 사진). */
    private void lockAttachable(UUID postId, UUID authorId, List<UUID> imageIds) {
        if (imageIds.isEmpty()) {
            return;
        }
        long attachable = images.lockByIds(imageIds).stream()
                .filter(row -> authorId.equals(row.uploaderId))
                .filter(row -> row.uploadedAt != null)
                .filter(row -> row.postId == null || postId.equals(row.postId))
                .count();
        if (attachable != imageIds.size()) {
            throw new InvalidImage();
        }
    }

    private void order(UUID postId, List<UUID> imageIds) {
        for (int index = 0; index < imageIds.size(); index++) {
            images.attach(imageIds.get(index), postId, index);
        }
    }

    /** 글에 묶인 공개 챌린지의 대사를 challenge 의 Port 로 한 번에 읽어 채운다. 가려졌거나 지워진 챌린지면 비워 둔다. */
    private List<CommunityPost> withChallenges(List<CommunityPost> rows) {
        List<UUID> ids = rows.stream()
                .map(CommunityPost::challenge)
                .filter(ref -> ref != null)
                .map(CommunityPost.ChallengeRef::id)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return rows;
        }
        Map<UUID, PublicChallengeLines.Line> lines = challengeLines.publicLines(ids);
        return rows.stream()
                .map(post -> {
                    if (post.challenge() == null) {
                        return post;
                    }
                    PublicChallengeLines.Line line = lines.get(post.challenge().id());
                    return post.withChallenge(line == null
                            ? null
                            : new CommunityPost.ChallengeRef(line.id(), line.line(), line.work(), line.character()));
                })
                .toList();
    }

    /** 글들에 붙은 사진을 한 번에 읽어 순서대로 채운다. */
    private List<CommunityPost> withImages(List<CommunityPost> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<PostImage>> byPost = new HashMap<>();
        images.attachedTo(rows.stream().map(CommunityPost::id).toList())
                .forEach(row -> byPost.computeIfAbsent(row.getPostId(), key -> new ArrayList<>())
                        .add(new PostImage(row.getId(), row.getObjectKey())));
        return rows.stream()
                .map(post -> post.withImages(byPost.getOrDefault(post.id(), List.of())))
                .toList();
    }

    public void incrementViewCount(UUID postId) {
        transaction.executeWithoutResult(status -> posts.incrementViewCount(postId));
    }

    public int likePost(UUID postId, UUID userId) {
        return required(transaction.execute(status -> {
            lockVisiblePost(postId, userId);
            likes.insertOnce(UUID.randomUUID(), postId, userId);
            return resyncLikeCount(postId);
        }));
    }

    public int unlikePost(UUID postId, UUID userId) {
        return required(transaction.execute(status -> {
            lockVisiblePost(postId, userId);
            likes.deleteByPostAndUser(postId, userId);
            return resyncLikeCount(postId);
        }));
    }

    public Page<CommunityComment> listComments(
            UUID postId,
            UUID viewerId,
            String cursor,
            Integer limit) {
        // 글 조회가 커서 해독보다 먼저다. 순서를 바꾸면 "없는 글 + 깨진 커서"가 404 대신 400이다.
        CommunityPost parent = loadVisiblePost(postId, viewerId);
        int size = clampLimit(limit);
        CommunityVisibilitySpecification.Fragment visibility =
                CommunityVisibilitySpecification.notBlocked("comment", viewerId);
        // 빈자리는 이 사람에게 보이는 답글을 잇는 자리다. 차단으로 가려진 답글만 남았으면 빈자리도 없다.
        CommunityVisibilitySpecification.Fragment visibleReply =
                CommunityVisibilitySpecification.notBlocked("reply", viewerId);
        Map<String, Object> parameters = new HashMap<>(visibility.parameters());
        parameters.putAll(visibleReply.parameters());
        parameters.put("postId", postId);
        parameters.put("viewerId", viewerId);
        parameters.put("fetchLimit", size + 1);
        StringBuilder cursorClause = new StringBuilder();
        if (cursor != null) {
            CommunityCursor.Cursor decoded = decodeCursor(cursor);
            cursorClause.append("""
                    AND (comment.created_at > :cursorCreatedAt
                         OR (comment.created_at = :cursorCreatedAt AND comment.id > :cursorId))
                    """);
            parameters.put("cursorCreatedAt", decoded.createdAt());
            parameters.put("cursorId", decoded.id());
        }

        List<CommunityComment> rows = list(tupleQuery(CommunityPostJpaRepository.COMMENT_FOR_VIEWER + """
                WHERE comment.post_id = :postId
                  AND ((comment.status = 'visible'
                        OR (comment.status = 'hidden' AND comment.author_id = CAST(:viewerId AS uuid)))
                       AND %s
                       OR (comment.status IN ('deleted', 'hidden')
                           AND EXISTS (SELECT 1 FROM community_comments reply
                                       WHERE reply.parent_comment_id = comment.id
                                         AND reply.status = 'visible'
                                         AND %s)))
                  %s
                ORDER BY comment.created_at ASC, comment.id ASC
                LIMIT :fetchLimit
                """.formatted(visibility.sql(), visibleReply.sql(), cursorClause), parameters)).stream()
                .map(row -> commentWithStatus(row, viewerId))
                .toList();

        boolean hasMore = rows.size() > size;
        List<CommunityComment> page = hasMore ? rows.subList(0, size) : rows;
        List<CommunityComment> items = named(parent, page, aliasMap(postId));
        String nextCursor = hasMore && !items.isEmpty()
                ? CommunityCursor.encode(items.getLast().createdAt(), items.getLast().id())
                : null;
        return new Page<>(items, nextCursor);
    }

    public CommunityComment createComment(
            UUID postId,
            UUID authorId,
            String body,
            boolean anonymous,
            UUID parentCommentId,
            WriteRequest request) {
        return required(transaction.execute(status -> {
            CommunityPost parent = loadPost(postId, authorId, false);
            ReplyPlace place = resolveReplyPlace(postId, parentCommentId, authorId);
            UUID rootCommentId = place == null ? null : place.root();
            if (anonymous && !parent.writtenAnonymouslyBy(authorId)) {
                aliases.ensureAlias(postId, authorId);
            }
            UUID id = UUID.randomUUID();
            insertOnce(request, () -> comments.saveAndFlush(new CommunityCommentEntity(
                    id,
                    postId,
                    authorId,
                    body,
                    anonymous,
                    rootCommentId,
                    ContentStatus.VISIBLE,
                    request == null ? null : request.id(),
                    request == null ? null : request.fingerprint())));
            posts.incrementCommentCount(postId);
            // 알림(SOMA-1304): 글에 단 댓글은 글쓴이에게, 특정 댓글에 단 답글은 그 댓글의 작성자에게. 같은 트랜잭션에서 남긴다.
            if (place == null) {
                notifier.commented(parent.authorId(), authorId, anonymous, false, postId, postId, id);
            } else {
                notifier.commented(place.targetAuthor(), authorId, anonymous, true, postId, place.target(), id);
            }
            CommunityComment created = loadComment(id, authorId);
            return created.named(parent, aliasMap(postId).get(created.authorId()));
        }));
    }

    public Optional<EarlierWrite> earlierComment(UUID authorId, UUID requestId) {
        return comments.findEarlier(authorId, requestId);
    }

    public CommunityComment getComment(UUID commentId, UUID viewerId) {
        CommunityComment comment = loadComment(commentId, viewerId);
        if (comment == null || comment.placeholder()) {
            throw new CommunityContentNotFound();
        }
        return comment.named(loadVisiblePost(comment.postId(), viewerId),
                aliasMap(comment.postId()).get(comment.authorId()));
    }

    /** 답글이 붙을 상위 댓글. 답글에 답하면 그 답글의 상위 댓글로 올린다(한 단계). 일반 댓글이면 {@code null}. */
    private ReplyPlace resolveReplyPlace(UUID postId, UUID targetId, UUID authorId) {
        if (targetId == null) {
            return null;
        }
        CommunityCommentJpaRepository.ReplyTarget target = comments.replyTarget(targetId)
                .filter(row -> row.getPostId().equals(postId) && row.getStatus() == ContentStatus.VISIBLE)
                .filter(row -> commentNotBlocked(targetId, authorId))
                .orElseThrow(ParentCommentNotFound::new);
        UUID root = target.getParentCommentId() != null ? target.getParentCommentId() : targetId;
        return new ReplyPlace(root, targetId, target.getAuthorId());
    }

    /** 답글이 붙을 상위 댓글(root)과, 사용자가 실제로 답하려던 댓글(target)·그 작성자. */
    private record ReplyPlace(UUID root, UUID target, UUID targetAuthor) {
    }

    public void deleteComment(UUID commentId, UUID authorId) {
        transaction.executeWithoutResult(status -> {
            CommunityCommentJpaRepository.LockedComment existing = comments.lockForDelete(commentId)
                    .filter(row -> row.getStatus() != ContentStatus.DELETED)
                    .orElseThrow(CommunityContentNotFound::new);
            if (!existing.getAuthorId().equals(authorId)) {
                requireCommentNotBlocked(commentId, authorId);
                throw new NotAuthor();
            }
            comments.updateStatus(commentId, ContentStatus.DELETED);
            posts.decrementCommentCount(existing.getPostId());
        });
    }

    public void createReport(
            UUID reporterId,
            String targetType,
            UUID targetId,
            String reason,
            String detail) {
        transaction.executeWithoutResult(status -> {
            ReportTargetType target = enumValue(ReportTargetType.class, targetType);
            UUID author = (target == ReportTargetType.POST
                    ? posts.authorWithoutStatus(targetId, ContentStatus.DELETED)
                    : comments.authorWithoutStatus(targetId, ContentStatus.DELETED))
                    .orElseThrow(CommunityContentNotFound::new);
            if (author.equals(reporterId)) {
                throw new ReportingOwnContent();
            }
            if (target == ReportTargetType.POST) {
                requirePostNotBlocked(targetId, reporterId);
            } else {
                requireCommentNotBlocked(targetId, reporterId);
            }
            try {
                reports.saveAndFlush(new CommunityReportEntity(
                        UUID.randomUUID(),
                        reporterId,
                        target,
                        targetId,
                        enumValue(ReportReason.class, reason),
                        detail,
                        ReportStatus.PENDING));
            } catch (DataIntegrityViolationException exception) {
                throw new DuplicateReport(exception);
            }
            hideWhenReportedEnough(target, targetId);
        });
    }

    /**
     * 서로 다른 {@value #AUTO_HIDE_REPORTERS}명의 처리 전 신고가 모이면 대상을 가린다. 챌린지 자체 신고와 같은 수다
     * (challenge.report). 탈퇴한 사람의 신고는 세지 않는다. 가린 글·댓글은 작성자 본인에게만 {@code status: hidden} 으로 보이고, 되살리는 것은 운영이
     * 한다. 대상 행을 잠그고 세므로 동시에 들어온 세 번째 신고가 서로를 못 보고 지나가지 않는다.
     */
    private void hideWhenReportedEnough(ReportTargetType target, UUID targetId) {
        if (target == ReportTargetType.POST) {
            posts.lock(targetId);
            if (reportedEnough(target, targetId)) posts.hide(targetId, ContentStatus.HIDDEN, ContentStatus.VISIBLE);
        } else {
            comments.lock(targetId);
            if (reportedEnough(target, targetId)) comments.hide(targetId, ContentStatus.HIDDEN, ContentStatus.VISIBLE);
        }
    }

    private boolean reportedEnough(ReportTargetType target, UUID targetId) {
        return reports.findReporters(target, targetId, ReportStatus.PENDING).stream()
                .filter(accounts::active).limit(AUTO_HIDE_REPORTERS).count() == AUTO_HIDE_REPORTERS;
    }

    public boolean writtenOpenlyBy(UUID postId, UUID personId) {
        return posts.writtenOpenlyBy(postId, personId, ContentStatus.VISIBLE).isPresent();
    }

    public boolean legacyBlockedEitherWay(UUID first, UUID second) {
        return !posts.legacyBlocks(first, second, Limit.of(1)).isEmpty();
    }

    public void createConversationReport(UUID reporterId, UUID conversationId, String reason, String detail) {
        transaction.executeWithoutResult(status -> {
            try {
                reports.saveAndFlush(new CommunityReportEntity(
                        UUID.randomUUID(),
                        reporterId,
                        ReportTargetType.CONVERSATION,
                        conversationId,
                        enumValue(ReportReason.class, reason),
                        detail,
                        ReportStatus.PENDING));
            } catch (DataIntegrityViolationException exception) {
                throw new DuplicateReport(exception);
            }
        });
    }

    private CommunityPost loadVisiblePost(UUID postId, UUID viewerId) {
        return loadPost(postId, viewerId, true);
    }

    /**
     * 보는 사람에게 보이는 글 하나. {@code ownHidden} 이면 본인의 가려진 글도 돌려준다(읽기). 쓰기의 대상을
     * 고를 때는 거짓으로 불러 가려진 글에 댓글이 달리지 않게 한다.
     */
    private CommunityPost loadPost(UUID postId, UUID viewerId, boolean ownHidden) {
        CommunityVisibilitySpecification.Fragment visibility =
                CommunityVisibilitySpecification.notBlocked("p", viewerId);
        Map<String, Object> parameters = new HashMap<>(visibility.parameters());
        parameters.put("postId", postId);
        parameters.put("viewerId", viewerId);
        List<CommunityPost> rows = list(tupleQuery(CommunityPostJpaRepository.POST_FOR_VIEWER + """
                WHERE p.id = :postId
                  AND %s
                  AND %s
                """.formatted(ownHidden ? SHOWN_POST : "p.status = 'visible'",
                        visibility.sql()), parameters)).stream()
                .map(row -> post(row, viewerId))
                .toList();
        if (rows.isEmpty()) {
            throw new CommunityContentNotFound();
        }
        return withChallenges(withImages(rows)).getFirst();
    }

    private void lockVisiblePost(UUID postId, UUID viewerId) {
        // 다시 세기 전에 쓰기를 줄 세운다. 기다린 요청은 앞의 커밋을 본다.
        if (posts.lockAuthorWithStatus(postId, ContentStatus.VISIBLE).isEmpty()) {
            throw new CommunityContentNotFound();
        }
        requirePostNotBlocked(postId, viewerId);
    }

    /**
     * 목록·상세에서 차단으로 보이지 않는 글은 id 로 바로 불러도 없는 글이다. 답이 다르면 그 차이로 차단 상대가 쓴 글임을 안다.
     */
    private void requirePostNotBlocked(UUID postId, UUID viewerId) {
        CommunityVisibilitySpecification.Fragment post =
                CommunityVisibilitySpecification.notBlocked("p", viewerId);
        Map<String, Object> parameters = new HashMap<>(post.parameters());
        parameters.put("postId", postId);
        requireFound(tupleQuery("""
                SELECT p.id AS id
                FROM community_posts p
                WHERE p.id = :postId AND %s
                """.formatted(post.sql()), parameters));
    }

    /** 댓글은 댓글이나 그 글이 차단으로 보이지 않으면 없는 댓글이다. */
    private void requireCommentNotBlocked(UUID commentId, UUID viewerId) {
        if (!commentNotBlocked(commentId, viewerId)) {
            throw new CommunityContentNotFound();
        }
    }

    private boolean commentNotBlocked(UUID commentId, UUID viewerId) {
        CommunityVisibilitySpecification.Fragment comment =
                CommunityVisibilitySpecification.notBlocked("comment", viewerId);
        CommunityVisibilitySpecification.Fragment post =
                CommunityVisibilitySpecification.notBlocked("p", viewerId);
        Map<String, Object> parameters = new HashMap<>(comment.parameters());
        parameters.putAll(post.parameters());
        parameters.put("commentId", commentId);
        return !list(tupleQuery("""
                SELECT comment.id AS id
                FROM community_comments comment
                JOIN community_posts p ON p.id = comment.post_id
                WHERE comment.id = :commentId AND %s AND %s
                """.formatted(comment.sql(), post.sql()), parameters)).isEmpty();
    }

    private static void requireFound(Query query) {
        if (list(query).isEmpty()) {
            throw new CommunityContentNotFound();
        }
    }

    /** 다시 세어 저장하고, 같은 트랜잭션에서 그 값을 읽는다. 고친 행은 이 트랜잭션이 잡고 있다. */
    private int resyncLikeCount(UUID postId) {
        if (posts.recountLikes(postId) == 0) {
            throw new CommunityContentNotFound();
        }
        return posts.likeCount(postId).orElseThrow(CommunityContentNotFound::new);
    }

    private CommunityComment loadComment(UUID commentId, UUID viewerId) {
        List<CommunityComment> rows = posts.commentWithAuthor(commentId).stream()
                .map(row -> commentWithStatus(row, viewerId))
                .toList();
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private Map<UUID, Integer> aliasMap(UUID postId) {
        Map<UUID, Integer> result = new HashMap<>();
        anonymousAliases.findAliasesByPostId(postId).forEach(row -> result.put(
                row.getUserId(), row.getOrdinal()));
        return result;
    }

    /** 글을 묶을 수 있는 챌린지인가 — 가려지지 않고 지워지지 않은 공개 챌린지. */
    private boolean publicChallengeExists(UUID challengeId) {
        return challengeLines.publicLines(List.of(challengeId)).containsKey(challengeId);
    }

    private Query tupleQuery(String sql, Map<String, ?> parameters) {
        Query query = entityManager.createNativeQuery(sql, Tuple.class);
        parameters.forEach(query::setParameter);
        return query;
    }

    /** 익명 댓글에 표시 이름을 붙인다. 무엇으로 붙일지는 Domain Model이 안다. */
    private static List<CommunityComment> named(
            CommunityPost post,
            List<CommunityComment> comments,
            Map<UUID, Integer> aliases) {
        return comments.stream()
                .map(comment -> comment.named(post, aliases.get(comment.authorId())))
                .toList();
    }

    private static CommunityPost post(Tuple row, UUID viewerId) {
        UUID authorId = row.get("author_id", UUID.class);
        return new CommunityPost(
                row.get("id", UUID.class),
                authorId,
                row.get("anonymous", Boolean.class),
                row.get("category_slug", String.class),
                row.get("category_name", String.class),
                row.get("author_nickname", String.class),
                row.get("title", String.class),
                row.get("body", String.class),
                row.get("like_count", Integer.class),
                row.get("comment_count", Integer.class),
                row.get("view_count", Integer.class),
                row.get("liked_by_me", Boolean.class),
                viewerId != null && viewerId.equals(authorId),
                utc(row, "created_at"),
                utc(row, "updated_at"),
                row.get("status", String.class),
                List.of(),
                challengeRef(row));
    }

    /** 글 행에는 챌린지 id 만 있다. 대사는 {@link #withChallenges} 가 challenge 의 Port 로 채운다. */
    private static CommunityPost.ChallengeRef challengeRef(Tuple row) {
        UUID id = row.get("challenge_id", UUID.class);
        return id == null ? null : new CommunityPost.ChallengeRef(id, null, null, null);
    }

    private static CommunityComment comment(Tuple row, UUID viewerId) {
        UUID authorId = row.get("author_id", UUID.class);
        return CommunityComment.visible(
                row.get("id", UUID.class),
                row.get("post_id", UUID.class),
                authorId,
                row.get("anonymous", Boolean.class),
                row.get("author_nickname", String.class),
                row.get("body", String.class),
                viewerId != null && viewerId.equals(authorId),
                utc(row, "created_at"),
                utc(row, "updated_at"));
    }

    private static CommunityComment commentWithStatus(Tuple row, UUID viewerId) {
        CommunityComment loaded = comment(row, viewerId)
                .withStatus(row.get("status", String.class))
                .withParent(row.get("parent_comment_id", UUID.class));
        return loaded.needsPlaceholder() ? loaded.asPlaceholder() : loaded;
    }

    private static OffsetDateTime utc(Tuple row, String alias) {
        return row.get(alias, Instant.class).atOffset(ZoneOffset.UTC);
    }

    private static CommunityCursor.Cursor decodeCursor(String cursor) {
        try {
            return CommunityCursor.decode(cursor);
        } catch (IllegalArgumentException exception) {
            throw new InvalidCursor();
        }
    }

    private static int clampLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.max(1, Math.min(limit, MAX_PAGE_SIZE));
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String value) {
        return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
    }

    private static <T> T required(T value) {
        return Objects.requireNonNull(value, "transaction returned no value");
    }

    /**
     * 새 글.
     *
     * @param imageIds 붙일 사진(보여 줄 순서)
     * @param challengeId 글을 묶을 공개 챌린지(없으면 {@code null})
     */
    record NewPost(String categorySlug, String title, String body, boolean anonymous, List<UUID> imageIds,
            UUID challengeId) {
    }

    /** 앱이 만든 요청 id 와 본문의 지문. */
    record WriteRequest(UUID id, String fingerprint) {
    }

    /** 고친 글과, 뗀 사진의 객체 삭제를 올린 장부 id. */
    record PostWrite(CommunityPost post, List<UUID> cleanupOperationIds) {
    }
}
