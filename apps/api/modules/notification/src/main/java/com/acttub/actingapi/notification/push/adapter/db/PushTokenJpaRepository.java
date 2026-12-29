package com.acttub.actingapi.notification.push.adapter.db;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.notification.push.schema.PushTokenEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PushTokenJpaRepository extends JpaRepository<PushTokenEntity, UUID> {

    /** 주인을 따지지 않는다 — 푸시 토큰을 갖고 있다는 것이 본인 확인이다(docs/specs/account/notification.md). */
    @Modifying
    @Query("""
            DELETE FROM PushTokenEntity token
            WHERE token.token = :token
            """)
    int deleteByToken(@Param("token") String token);

    /** 가장 최근에 맡긴 {@code keep}개만 남긴다. */
    @Modifying
    @Query("""
            DELETE FROM PushTokenEntity token
            WHERE token.userId = :userId
              AND token.id NOT IN (SELECT recent.id FROM PushTokenEntity recent
                                   WHERE recent.userId = :userId
                                   ORDER BY recent.updatedAt DESC, recent.id
                                   LIMIT :keep)
            """)
    int deleteAllButLatest(@Param("userId") UUID userId, @Param("keep") int keep);

    /** 연습 알림 후보들의 단말. 회원마다 맡긴 순서다. */
    List<PushTokenEntity> findByUserIdInOrderByUserIdAscCreatedAtAsc(Collection<UUID> userIds);
}
