package com.acttub.actingapi.content.support;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code support_inquiries} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). */
interface SupportInquiryJpaRepository extends Repository<SupportInquiryEntity, UUID> {

    SupportInquiryEntity save(SupportInquiryEntity inquiry);

    @Query("""
            select i from SupportInquiryEntity i
            where i.userId = :userId
            order by i.createdAt desc, i.id desc
            """)
    List<SupportInquiryEntity> listByUser(UUID userId, Limit limit);

    @Query("""
            select i from SupportInquiryEntity i
            where :status is null or i.status = :status
            order by i.createdAt desc, i.id desc
            """)
    List<SupportInquiryEntity> list(String status, Limit limit);

    @Query("""
            select i from SupportInquiryEntity i
            where i.id = :id
            """)
    Optional<SupportInquiryEntity> find(UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update SupportInquiryEntity i set i.status = :status where i.id = :id")
    int updateStatus(UUID id, String status);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from SupportInquiryEntity i where i.userId = :userId")
    void deleteByUser(UUID userId);
}
