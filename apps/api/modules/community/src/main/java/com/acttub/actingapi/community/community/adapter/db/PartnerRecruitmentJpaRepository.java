package com.acttub.actingapi.community.community.adapter.db;

import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.community.community.schema.PartnerRecruitmentEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** {@code community_partner_recruitments} 를 읽고 쓰는 문장. */
interface PartnerRecruitmentJpaRepository extends JpaRepository<PartnerRecruitmentEntity, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PartnerRecruitmentEntity r where r.postId = :postId")
    Optional<PartnerRecruitmentEntity> lockByPostId(UUID postId);
}
