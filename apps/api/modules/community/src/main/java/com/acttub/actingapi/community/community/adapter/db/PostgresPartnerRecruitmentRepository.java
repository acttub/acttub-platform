package com.acttub.actingapi.community.community.adapter.db;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.acttub.actingapi.account.auth.app.AccountRowLock;
import com.acttub.actingapi.community.community.app.AuthorNotActive;
import com.acttub.actingapi.community.community.app.CommunityContentNotFound;
import com.acttub.actingapi.community.community.app.CommunityRepository;
import com.acttub.actingapi.community.community.app.NotAuthor;
import com.acttub.actingapi.community.community.app.PartnerRecruitmentRepository;
import com.acttub.actingapi.community.community.domain.CommunityPost;
import com.acttub.actingapi.community.community.domain.PartnerRecruitment;
import com.acttub.actingapi.community.community.schema.PartnerRecruitmentEntity;
import com.acttub.actingapi.platform.schema.ContentStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 모집 정보를 Spring Data JPA 로 저장한다. 글 쓰기는 {@link CommunityRepository} 를 그대로 써서 같은 트랜잭션에 묶는다. */
@Repository
class PostgresPartnerRecruitmentRepository implements PartnerRecruitmentRepository {
    /** 모집 글은 자유 칸에 쓴다. 꺼진 상대역 구함(partner) 분류는 되살리지 않는다. */
    static final String CATEGORY_SLUG = "free";

    private final PartnerRecruitmentJpaRepository recruitments;
    private final CommunityPostJpaRepository posts;
    private final CommunityRepository community;
    private final AccountRowLock accounts;
    private final TransactionTemplate transaction;
    private final Clock clock;

    PostgresPartnerRecruitmentRepository(
            PartnerRecruitmentJpaRepository recruitments,
            CommunityPostJpaRepository posts,
            CommunityRepository community,
            AccountRowLock accounts,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.recruitments = recruitments;
        this.posts = posts;
        this.community = community;
        this.accounts = accounts;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public CommunityPost create(
            UUID authorId, String title, String body, String roles, String timeSlots, String practiceMode,
            CommunityRepository.WriteRequest request) {
        return transaction.execute(status -> {
            // 탈퇴가 잡는 것과 같은 계정 행을 먼저 잡는다. 쓰기가 먼저면 탈퇴가 마감하고, 탈퇴가 먼저면 쓰지 않는다.
            if (!accounts.lockActive(authorId)) {
                throw new AuthorNotActive();
            }
            CommunityPost post = community.createPost(authorId,
                    new CommunityRepository.NewPost(CATEGORY_SLUG, title, body, false, List.of(), null), request);
            recruitments.saveAndFlush(new PartnerRecruitmentEntity(post.id(), roles, timeSlots, practiceMode));
            return post;
        });
    }

    @Override
    public Map<UUID, PartnerRecruitment> find(Collection<UUID> postIds) {
        return recruitments.findAllById(postIds).stream()
                .map(PostgresPartnerRecruitmentRepository::recruitment)
                .collect(Collectors.toMap(PartnerRecruitment::postId, Function.identity()));
    }

    @Override
    public PartnerRecruitment close(UUID postId, UUID userId) {
        return transaction.execute(status -> {
            UUID owner = posts.lockAuthorWithoutStatus(postId, ContentStatus.DELETED)
                    .orElseThrow(CommunityContentNotFound::new);
            PartnerRecruitmentEntity row = recruitments.lockByPostId(postId)
                    .orElseThrow(CommunityContentNotFound::new);
            if (!owner.equals(userId)) {
                // 차단·숨김으로 보이지 않는 글은 없는 글과 같은 404 다. 답이 다르면 그 차이로 차단 상대의 글임을 안다.
                community.getPost(postId, userId);
                throw new NotAuthor();
            }
            row.close(clock.instant());
            recruitments.saveAndFlush(row);
            return recruitment(row);
        });
    }

    private static PartnerRecruitment recruitment(PartnerRecruitmentEntity row) {
        OffsetDateTime closedAt = row.getClosedAt() == null ? null : row.getClosedAt().atOffset(ZoneOffset.UTC);
        return new PartnerRecruitment(
                row.getPostId(), row.getRoles(), row.getTimeSlots(), row.getPracticeMode(), row.getStatus(), closedAt);
    }
}
