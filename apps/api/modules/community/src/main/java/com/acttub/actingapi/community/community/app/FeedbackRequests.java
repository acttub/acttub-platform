package com.acttub.actingapi.community.community.app;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import com.acttub.actingapi.community.community.domain.CommunityPost;

/**
 * 피드백 요청 글과 연습 영상의 연결을 저장소에 요구하는 것(community.feedback, SOMA-1307). 영상은 복사하지 않고 가리킨다.
 */
public interface FeedbackRequests {

    /** 연결 한 건. {@code videoId} 는 원본 영상 행이 지워지면 {@code null} 이다. */
    record Link(UUID postId, UUID videoId, int durationMs, boolean withdrawn) {
    }

    /**
     * 글을 만들고 영상 연결을 같은 트랜잭션에 넣는다. 둘 중 하나가 실패하면 둘 다 없던 일이 된다.
     *
     * @param createPost 글 쓰기. 이 트랜잭션에 참여해 부른다
     */
    CommunityPost createWithVideo(UUID videoId, int durationMs, Supplier<CommunityPost> createPost);

    /** 글들의 연결, 글 id 로. 피드백 요청이 아닌 글은 들어 있지 않다. */
    Map<UUID, Link> find(Collection<UUID> postIds);

    /**
     * 공개를 철회한다. 이미 철회했으면 처음 시각을 둔다.
     *
     * @return 연결이 있었으면 true
     */
    boolean withdraw(UUID postId);
}
