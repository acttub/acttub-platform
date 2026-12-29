package com.acttub.actingapi.community.challenge;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.Tuple;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code user_blocks} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). 방향마다 한 행이다. */
interface UserBlockJpaRepository extends Repository<UserBlockEntity, UUID> {

    /** 이미 차단했으면 0행이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into UserBlockEntity (id, blockerId, blockedId, createdAt) values (:id, :blockerId, :blockedId, :now)
            on conflict (blockerId, blockedId) do nothing
            """)
    int insertUnlessBlocked(UUID id, UUID blockerId, UUID blockedId, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserBlockEntity b where b.blockerId = :blockerId and b.blockedId = :blockedId")
    int remove(UUID blockerId, UUID blockedId);

    @Query("""
            select b.id from UserBlockEntity b
            where (b.blockerId = :first and b.blockedId = :second)
               or (b.blockerId = :second and b.blockedId = :first)
            """)
    List<UUID> eitherWay(UUID first, UUID second, Limit limit);

    @NativeQuery("""
            SELECT b.blocked_id,coalesce(p.name,'배우') AS name,b.created_at FROM user_blocks b
            LEFT JOIN user_profiles p ON p.user_id=b.blocked_id
            WHERE b.blocker_id=:viewer ORDER BY b.created_at DESC,b.id DESC
            """)
    List<Tuple> byUser(UUID viewer);
}
