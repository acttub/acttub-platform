package com.acttub.actingapi.community.community.adapter.db;

import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.community.community.app.CommunityRepository.EarlierWrite;
import com.acttub.actingapi.community.community.schema.CommunityCommentEntity;
import com.acttub.actingapi.platform.schema.ContentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface CommunityCommentJpaRepository extends JpaRepository<CommunityCommentEntity, UUID> {
    @Query("""
            select new com.acttub.actingapi.community.community.app.CommunityRepository$EarlierWrite(comment.id, comment.requestFingerprint)
            from CommunityCommentEntity comment where comment.authorId = :authorId and comment.requestId = :requestId
            """)
    Optional<EarlierWrite> findEarlier(UUID authorId, UUID requestId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE CommunityCommentEntity comment
            SET comment.status = :status,
                comment.updatedAt = CURRENT_TIMESTAMP
            WHERE comment.id = :commentId
            """)
    int updateStatus(UUID commentId, ContentStatus status);

    /** 지우려는 댓글을 잠가 읽는다. 작성자 행은 FK 로 늘 있어 조인하지 않는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select comment.postId as postId, comment.authorId as authorId, comment.status as status
            from CommunityCommentEntity comment
            where comment.id = :commentId
            """)
    Optional<LockedComment> lockForDelete(UUID commentId);

    /** 글쓴이. {@code status} 가 아닌 댓글만 본다. */
    @Query("select comment.authorId from CommunityCommentEntity comment where comment.id = :commentId and comment.status <> :status")
    Optional<UUID> authorWithoutStatus(UUID commentId, ContentStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select comment.id from CommunityCommentEntity comment where comment.id = :commentId")
    Optional<UUID> lock(UUID commentId);

    /** 보이는 댓글을 가린다. 이미 가려졌거나 지운 것은 0행이다. updated_at 은 그대로다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CommunityCommentEntity comment set comment.status = :hidden where comment.id = :commentId and comment.status = :visible")
    int hide(UUID commentId, ContentStatus hidden, ContentStatus visible);

    /** 답글의 대상이 될 댓글의 위치와 상태. */
    @Query("""
            select comment.postId as postId, comment.parentCommentId as parentCommentId, comment.authorId as authorId,
                   comment.status as status
            from CommunityCommentEntity comment
            where comment.id = :commentId
            """)
    Optional<ReplyTarget> replyTarget(UUID commentId);

    interface ReplyTarget {
        UUID getPostId();

        UUID getParentCommentId();

        UUID getAuthorId();

        ContentStatus getStatus();
    }

    interface LockedComment {
        UUID getPostId();

        UUID getAuthorId();

        ContentStatus getStatus();
    }
}
