package com.acttub.actingapi.community.community;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.ContentStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Tuple;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;

/** {@code community_posts} 를 읽고 쓰는 문장. 수를 바꾸는 문장은 읽고 쓰는 두 문장으로 풀지 않고 한 문장으로 둔다. */
interface CommunityPostJpaRepository extends JpaRepository<CommunityPostEntity, UUID> {
    @Query("""
            select new com.acttub.actingapi.community.community.EarlierWrite(post.id, post.requestFingerprint)
            from CommunityPostEntity post where post.authorId = :authorId and post.requestId = :requestId
            """)
    Optional<EarlierWrite> findEarlier(UUID authorId, UUID requestId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE CommunityPostEntity post
            SET post.title = :title,
                post.body = :body,
                post.updatedAt = CURRENT_TIMESTAMP
            WHERE post.id = :postId
            """)
    int updateContent(UUID postId, String title, String body);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE CommunityPostEntity post
            SET post.status = :status,
                post.updatedAt = CURRENT_TIMESTAMP
            WHERE post.id = :postId
            """)
    int updateStatus(UUID postId, ContentStatus status);

    /** 글쓴이. {@code status} 인 글만 본다. */
    @Query("select post.authorId from CommunityPostEntity post where post.id = :postId and post.status = :status")
    Optional<UUID> authorWithStatus(UUID postId, ContentStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select post.authorId from CommunityPostEntity post where post.id = :postId and post.status = :status")
    Optional<UUID> lockAuthorWithStatus(UUID postId, ContentStatus status);

    /** 글쓴이. {@code status} 가 아닌 글만 본다. */
    @Query("select post.authorId from CommunityPostEntity post where post.id = :postId and post.status <> :status")
    Optional<UUID> authorWithoutStatus(UUID postId, ContentStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select post.authorId from CommunityPostEntity post where post.id = :postId and post.status <> :status")
    Optional<UUID> lockAuthorWithoutStatus(UUID postId, ContentStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select post.id from CommunityPostEntity post where post.id = :postId")
    Optional<UUID> lock(UUID postId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CommunityPostEntity post set post.viewCount = post.viewCount + 1 where post.id = :postId")
    int incrementViewCount(UUID postId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CommunityPostEntity post set post.commentCount = post.commentCount + 1 where post.id = :postId")
    int incrementCommentCount(UUID postId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update CommunityPostEntity post
            set post.commentCount = greatest(post.commentCount - 1, 0)
            where post.id = :postId
            """)
    int decrementCommentCount(UUID postId);

    /** 저장된 수에 더하지 않고 좋아요 행을 다시 센다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update CommunityPostEntity post
            set post.likeCount = (
                select count(communityLike) from CommunityPostLikeEntity communityLike
                where communityLike.postId = post.id)
            where post.id = :postId
            """)
    int recountLikes(UUID postId);

    @Query("select post.likeCount from CommunityPostEntity post where post.id = :postId")
    Optional<Integer> likeCount(UUID postId);

    /** 보이는 글을 가린다. 이미 가려졌거나 지운 것은 0행이다. updated_at 은 그대로다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CommunityPostEntity post set post.status = :hidden where post.id = :postId and post.status = :visible")
    int hide(UUID postId, ContentStatus hidden, ContentStatus visible);

    /** 보는 사람({@code :viewerId})에게 줄 글 한 줄. 목록과 상세가 함께 쓴다. */
    String POST_FOR_VIEWER = """
            SELECT p.id AS id,
            p.author_id AS author_id,
            p.anonymous AS anonymous,
            category.slug AS category_slug,
            category.name AS category_name,
            CASE WHEN author.status = 'deactivated'
                 THEN '탈퇴한 사용자'
                 ELSE coalesce(author_profile.name, '배우') END AS author_nickname,
            p.title AS title,
            p.body AS body,
            p.like_count AS like_count,
            p.comment_count AS comment_count,
            p.view_count AS view_count,
            p.created_at AS created_at,
            p.updated_at AS updated_at,
            p.status AS status,
            p.challenge_id AS challenge_id,
            EXISTS (
                SELECT 1 FROM community_post_likes viewer_like
                WHERE viewer_like.post_id = p.id AND viewer_like.user_id = :viewerId
            ) AS liked_by_me
            FROM community_posts p
            JOIN community_categories category ON category.id = p.category_id
            JOIN users author ON author.id = p.author_id
            LEFT JOIN user_profiles author_profile ON author_profile.user_id = p.author_id
            """;
    String COMMENT_FOR_VIEWER = """
            SELECT
            comment.id AS id,
            comment.post_id AS post_id,
            comment.author_id AS author_id,
            comment.anonymous AS anonymous,
            CASE WHEN author.status = 'deactivated'
                 THEN '탈퇴한 사용자'
                 ELSE coalesce(author_profile.name, '배우') END AS author_nickname,
            comment.body AS body,
            comment.created_at AS created_at,
            comment.updated_at AS updated_at,
            comment.status AS status,
            comment.parent_comment_id AS parent_comment_id
            FROM community_comments comment
            JOIN users author ON author.id = comment.author_id
            LEFT JOIN user_profiles author_profile ON author_profile.user_id = comment.author_id
            """;

    @NativeQuery(COMMENT_FOR_VIEWER + " WHERE comment.id = :commentId")
    List<Tuple> commentWithAuthor(UUID commentId);

    @Query("""
            select post.id from CommunityPostEntity post
            where post.id = :postId
              and (post.authorId = :personId and post.anonymous = false
                   or exists (select 1 from CommunityCommentEntity comment
                              where comment.postId = post.id and comment.authorId = :personId
                                and comment.anonymous = false and comment.status = :visible))
            """)
    Optional<UUID> writtenOpenlyBy(UUID postId, UUID personId, ContentStatus visible);

    @Query("""
            select b.id from CommunityBlockEntity b
            where (b.blockerId = :first and b.blockedId = :second)
               or (b.blockerId = :second and b.blockedId = :first)
            """)
    List<UUID> legacyBlocks(UUID first, UUID second, Limit limit);
}
