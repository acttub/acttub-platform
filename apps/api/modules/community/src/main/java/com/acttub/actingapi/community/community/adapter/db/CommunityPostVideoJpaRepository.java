package com.acttub.actingapi.community.community.adapter.db;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.community.community.schema.CommunityPostVideoEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface CommunityPostVideoJpaRepository extends JpaRepository<CommunityPostVideoEntity, UUID> {

    /** 처음 철회한 시각을 지킨다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE CommunityPostVideoEntity link
            SET link.withdrawnAt = :now
            WHERE link.id = :postId
              AND link.withdrawnAt IS NULL
            """)
    int withdraw(@Param("postId") UUID postId, @Param("now") Instant now);
}
