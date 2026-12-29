package com.acttub.actingapi.community.community.adapter.db;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.acttub.actingapi.community.community.app.FeedbackRequests;
import com.acttub.actingapi.community.community.domain.CommunityPost;
import com.acttub.actingapi.community.community.schema.CommunityPostVideoEntity;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 피드백 요청 연결의 저장. 글 쓰기({@code PostgresCommunityRepository.createPost})는 자기 트랜잭션 템플릿으로 도는데 같은
 * 트랜잭션 관리자라 여기서 연 트랜잭션에 참여한다 — 글과 연결이 함께 커밋되거나 함께 되돌려진다.
 */
@Repository
class PostgresFeedbackRequests implements FeedbackRequests {
    private final CommunityPostVideoJpaRepository links;
    private final TransactionTemplate transaction;

    PostgresFeedbackRequests(CommunityPostVideoJpaRepository links, PlatformTransactionManager transactions) {
        this.links = links;
        this.transaction = new TransactionTemplate(transactions);
    }

    @Override
    public CommunityPost createWithVideo(UUID videoId, int durationMs, Supplier<CommunityPost> createPost) {
        return transaction.execute(status -> {
            CommunityPost post = createPost.get();
            links.saveAndFlush(new CommunityPostVideoEntity(post.id(), videoId, durationMs));
            return post;
        });
    }

    @Override
    public Map<UUID, Link> find(Collection<UUID> postIds) {
        return links.findAllById(postIds).stream()
                .map(link -> new Link(link.getId(), link.videoId(), link.durationMs(), link.withdrawnAt() != null))
                .collect(Collectors.toMap(Link::postId, Function.identity()));
    }

    @Override
    public boolean withdraw(UUID postId) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            if (!links.existsById(postId)) {
                return false;
            }
            links.withdraw(postId, Instant.now());
            return true;
        }));
    }
}
