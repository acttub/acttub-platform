package com.acttub.actingapi.community.community;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** {@code community_partner_recruitments} 를 읽고 쓰는 문장. */
interface PartnerRecruitmentJpaRepository extends JpaRepository<PartnerRecruitmentEntity, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PartnerRecruitmentEntity r where r.postId = :postId")
    Optional<PartnerRecruitmentEntity> lockByPostId(UUID postId);

    /** 닫힌 시각은 계정을 닫은 시각과 같아야 하므로 자르지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update PartnerRecruitmentEntity r set r.status = :closed, r.closedAt = :now
            where r.status = :open
              and r.postId in (select p.id from CommunityPostEntity p where p.authorId = :userId)
            """)
    void closeByAuthor(UUID userId, Instant now, String open, String closed);
}
