package com.acttub.actingapi.community.community.app;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.community.community.domain.CommunityPost;
import com.acttub.actingapi.community.community.domain.PartnerRecruitment;

/** 연습 파트너 모집 정보(SOMA-1309)가 저장소에 요구하는 것. 구현은 {@code adapter/db/PostgresPartnerRecruitmentRepository}. */
public interface PartnerRecruitmentRepository {

    /**
     * 자유 칸에 실명 글을 쓰고 모집 정보를 한 트랜잭션에서 붙인다. 어느 하나가 실패하면 둘 다 남지 않는다.
     *
     * @param request 글에 남길 요청 id 와 지문. 요청 id 를 보내지 않은 쓰기면 {@code null}
     * @throws AuthorNotActive 글쓴이의 계정이 활성이 아닐 때(탈퇴가 먼저 끝났다)
     * @throws CommunityContentNotFound 쓸 분류(자유)가 없을 때
     */
    CommunityPost create(UUID authorId, String title, String body, String roles, String timeSlots, String practiceMode,
            CommunityRepository.WriteRequest request);

    /** 글 id 들의 모집 정보. 모집 글이 아닌 글은 키에 없다. */
    Map<UUID, PartnerRecruitment> find(Collection<UUID> postIds);

    /**
     * 모집을 마감한다. 이미 마감했으면 그대로 돌려준다.
     *
     * @throws CommunityContentNotFound 글이 없거나 지워졌거나 모집 글이 아닐 때
     * @throws NotAuthor 글쓴이가 아닐 때
     */
    PartnerRecruitment close(UUID postId, UUID userId);
}
