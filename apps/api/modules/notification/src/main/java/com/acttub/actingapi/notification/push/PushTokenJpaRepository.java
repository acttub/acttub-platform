package com.acttub.actingapi.notification.push;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface PushTokenJpaRepository extends Repository<PushTokenEntity, UUID> {

    /** 주인을 따지지 않는다 — 푸시 토큰을 갖고 있다는 것이 본인 확인이다(apps/api/CONTRACT.md §6-10). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            DELETE FROM PushTokenEntity token
            WHERE token.token = :token
            """)
    int deleteByToken(String token);

    /** 가장 최근에 맡긴 {@code keep}개만 남긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            DELETE FROM PushTokenEntity token
            WHERE token.userId = :userId
              AND token.id NOT IN (SELECT recent.id FROM PushTokenEntity recent
                                   WHERE recent.userId = :userId
                                   ORDER BY recent.updatedAt DESC, recent.id
                                   LIMIT :keep)
            """)
    int deleteAllButLatest(UUID userId, int keep);

    /** 연습 알림 후보들의 단말. 회원마다 맡긴 순서다. */
    List<PushTokenEntity> findByUserIdInOrderByUserIdAscCreatedAtAsc(Collection<UUID> userIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PushTokenEntity t where t.userId = :userId")
    void deleteForUser(UUID userId);

    /** 프로필 토글을 같은 문장에서 확인한다. 기존 토큰이면 이전 주인에게서 이 기기의 새 주인으로 옮긴다. */
    @NativeQuery("""
            WITH registered AS (
                INSERT INTO push_tokens(user_id,token,platform,locale,app_version)
                SELECT :userId,:token,:platform,:locale,:appVersion
                WHERE NOT EXISTS (SELECT 1
                                  FROM user_profiles
                                  WHERE user_id=:userId
                                    AND NOT notify_analysis_done
                                    AND NOT notify_challenge
                                    AND NOT notify_evening_reminder)
                ON CONFLICT(token)
                DO UPDATE SET user_id=EXCLUDED.user_id,
                              platform=EXCLUDED.platform,
                              locale=EXCLUDED.locale,
                              app_version=EXCLUDED.app_version,
                              updated_at=now()
                RETURNING id
            )
            SELECT id FROM registered
            """)
    List<UUID> register(UUID userId, String token, String platform, String locale, String appVersion);

    /** 회차를 만든 지 1초 안에 끝난 분석은 대화 화면에 늦은 알림이 뜨지 않도록 거른다. */
    @NativeQuery("""
            SELECT push.token, push.locale
            FROM push_tokens push
            LEFT JOIN user_profiles profile ON profile.user_id=push.user_id
            WHERE push.user_id IN (SELECT user_id FROM practices
                                   WHERE id=:sessionId AND created_at <= now() - interval '1 second')
              AND COALESCE(profile.notify_analysis_done,true)
            ORDER BY push.created_at
            """)
    List<PushTarget> analysisDoneTargets(UUID sessionId);

    record Device(String token, String locale, String appVersion) {
        PushTarget target() {
            return new PushTarget(token, locale);
        }
    }

    /** 발음 보고서와 초대 보상은 분석 완료 토글을 따른다. 프로필 행이 없으면 켜진 것으로 본다. */
    @NativeQuery("""
            SELECT push.token, push.locale, push.app_version
            FROM push_tokens push
            LEFT JOIN user_profiles profile ON profile.user_id=push.user_id
            WHERE push.user_id=:userId AND COALESCE(profile.notify_analysis_done,true)
            ORDER BY push.created_at
            """)
    List<Device> optedIn(UUID userId);

    @Query("""
            select new com.acttub.actingapi.notification.push.PushTarget(push.token, push.locale)
            from PushTokenEntity push
            where push.userId = :userId
            order by push.createdAt
            """)
    List<PushTarget> directMessageTargets(UUID userId);
}
