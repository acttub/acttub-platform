package com.acttub.actingapi.community.community;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 글과 피드백 영상을 한 트랜잭션에서 연결한다. 영상 행을 지우면 연결의 videoId는 null이다. */
interface FeedbackRequests extends Repository<CommunityPostVideoEntity, UUID> {
    record Link(UUID postId, UUID videoId, int durationMs, boolean withdrawn) {}

    CommunityPostVideoEntity saveAndFlush(CommunityPostVideoEntity entity);
    List<CommunityPostVideoEntity> findAllById(Iterable<UUID> ids);
    boolean existsById(UUID id);

    @Transactional
    default CommunityPost createWithVideo(UUID videoId, int durationMs, Supplier<CommunityPost> createPost) {
        CommunityPost post = createPost.get();
        saveAndFlush(new CommunityPostVideoEntity(post.id(), videoId, durationMs));
        return post;
    }

    default Map<UUID, Link> find(Collection<UUID> postIds) {
        return findAllById(postIds).stream()
                .map(link -> new Link(link.getId(), link.videoId, link.durationMs, link.withdrawnAt != null))
                .collect(Collectors.toMap(Link::postId, Function.identity()));
    }

    @Transactional
    default boolean withdraw(UUID postId) {
        if (!existsById(postId)) return false;
        withdraw(postId, Instant.now());
        return true;
    }

    /** 처음 철회한 시각을 지킨다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE CommunityPostVideoEntity link
            SET link.withdrawnAt = :now
            WHERE link.id = :postId
              AND link.withdrawnAt IS NULL
            """)
    int withdraw(UUID postId, Instant now);
}
