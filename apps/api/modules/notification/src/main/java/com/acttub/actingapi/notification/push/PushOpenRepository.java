package com.acttub.actingapi.notification.push;

import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 푸시를 눌러 앱을 연 기록은 엔티티가 없어 같은 기능의 토큰 저장소와 매핑을 공유한다. */
interface PushOpenRepository extends Repository<PushTokenEntity, UUID> {
    /** 활성 계정만 한 번에 골라 넣는다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO push_opens(user_id,kind,reminder_kind,template_id,platform,app_version)
            SELECT id,:kind,:reminderKind,:templateId,:platform,:appVersion
            FROM users
            WHERE id=:userId AND status='active'
            """, nativeQuery = true)
    void record(UUID userId, String kind, String reminderKind, String templateId, String platform, String appVersion);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM push_opens WHERE user_id=:userId", nativeQuery = true)
    void deleteForUser(UUID userId);
}
