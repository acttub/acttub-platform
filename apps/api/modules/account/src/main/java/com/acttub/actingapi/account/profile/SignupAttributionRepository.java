package com.acttub.actingapi.account.profile;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 최초 유입 출처와 가입 직후 답은 처음 온 값만 남긴다. */
interface SignupAttributionRepository extends Repository<UserSignupAttributionEntity, UUID> {
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into UserSignupAttributionEntity
                (userId, source, platform, channel, medium, campaign, adGroup, adCreative, content, term,
                 subPublisher, recordedVia)
            values
                (:userId, :source, :platform, :channel, :medium, :campaign, :adGroup, :adCreative, :content,
                 :term, :subPublisher, :recordedVia)
            on conflict (userId) do nothing
            """)
    void insertFirst(
            UUID userId, String source, String platform, String channel, String medium, String campaign,
            String adGroup, String adCreative, String content, String term, String subPublisher, String recordedVia);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into UserAirbridgeDeviceLookupEntity (userId, platform, deviceUuid)
            select :userId, :platform, :deviceUuid
            where not exists (select 1 from UserSignupAttributionEntity a where a.userId = :userId)
            on conflict do nothing
            """)
    void insertDevice(UUID userId, String platform, String deviceUuid);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into UserDiscoveryAnswerEntity (userId, source, detail, otherText)
            values (:userId, :source, :detail, :otherText)
            on conflict (userId) do nothing
            """)
    void insertAnswer(UUID userId, String source, String detail, String otherText);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            delete from UserSignupAttributionEntity a
            where a.source = 'web_utm'
              and a.recordedAt < :before
            """)
    int deleteExpiredWebAttributions(Instant before);

    /** 탈퇴와 게스트 이관에서 유입 기록과 재조회용 기기 ID를 차례로 지운다. */
    default void discardAttribution(UUID userId) {
        deleteAttribution(userId);
        deleteLookup(userId);
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserSignupAttributionEntity a where a.userId = :userId")
    void deleteAttribution(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserAirbridgeDeviceLookupEntity l where l.userId = :userId")
    void deleteLookup(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserDiscoveryAnswerEntity a where a.userId = :userId")
    void deleteAnswer(UUID userId);

    /** 기기 ID 는 로그에 싣지 않는다 — 이 레코드를 문자열로 찍지 않는다. */
    record Lookup(UUID userId, String platform, String deviceUuid, Instant createdAt, int attempts) {
        @Override
        public String toString() {
            return "Lookup[attempts=" + attempts + "]";
        }
    }

    @Query("""
            select new com.acttub.actingapi.account.profile.SignupAttributionRepository$Lookup(
                   l.userId, l.platform, l.deviceUuid, l.createdAt, l.attempts)
            from UserAirbridgeDeviceLookupEntity l
            where l.nextAttemptAt <= :now
            order by l.nextAttemptAt
            """)
    List<Lookup> due(Instant now, Limit limit);

    @Query("select 1 from UserSignupAttributionEntity a where a.userId = :userId")
    Integer attributionOf(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserAirbridgeDeviceLookupEntity l
            set l.attempts = l.attempts + 1, l.nextAttemptAt = :nextAttemptAt
            where l.userId = :userId
            """)
    void retryAt(UUID userId, Instant nextAttemptAt);
}
