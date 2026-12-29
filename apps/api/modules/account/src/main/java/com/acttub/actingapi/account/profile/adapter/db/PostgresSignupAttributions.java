package com.acttub.actingapi.account.profile.adapter.db;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountRowLock;
import com.acttub.actingapi.account.auth.app.SignupUtm;
import com.acttub.actingapi.account.auth.app.SignupUtmRecorder;
import com.acttub.actingapi.account.profile.app.DiscoveryAnswerOwnership;
import com.acttub.actingapi.account.profile.app.SignupAttributionOwnership;
import com.acttub.actingapi.account.profile.app.SignupAttributionRepository;
import com.acttub.actingapi.account.profile.domain.DiscoveryAnswer;
import com.acttub.actingapi.account.profile.domain.SignupAttribution;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 가입한 사람이 어디서 왔는지의 기록 셋({@code user_signup_attributions}·{@code user_airbridge_device_lookups}·
 * {@code user_discovery_answers}). 최초 유입 출처를 적는 문장은 앱의 설치 귀속과 웹의 광고 표시 값이 함께 쓴다.
 */
@Repository
class PostgresSignupAttributions
        implements SignupAttributionRepository, SignupUtmRecorder, SignupAttributionOwnership, DiscoveryAnswerOwnership {

    private final EntityManager entityManager;
    private final TransactionTemplate transaction;
    private final AccountRowLock accountRows;

    PostgresSignupAttributions(
            EntityManager entityManager, PlatformTransactionManager transactionManager, AccountRowLock accountRows) {
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
        this.accountRows = accountRows;
    }

    /** 웹 가입의 트랜잭션에 참여한다. 방금 만든 계정이라 활성인지 다시 보지 않는다. */
    @Override
    public void record(UUID userId, SignupUtm utm) {
        SignupAttribution attribution = SignupAttribution.ofWebUtm(
                utm.source(), utm.medium(), utm.campaign(), utm.content(), utm.term());
        if (attribution != null) {
            insertFirst(userId, attribution, SignupAttribution.RECORDED_VIA_WEB);
        }
    }

    /**
     * 처음 온 값만 남긴다 — {@code ON CONFLICT DO NOTHING}. 탈퇴와 겹치면 같은 {@code users} 행을 잡고
     * 활성인지 본다: 탈퇴가 먼저면 쓰지 않는다. 탈퇴는 이 표의 행을 지우므로, 확인 없이 쓰면
     * 파기한 유입 기록이 다시 생긴다.
     */
    @Override
    public boolean recordSignupAttribution(UUID userId, SignupAttribution attribution, String recordedVia) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            if (!accountRows.lockActive(userId)) {
                return false;
            }
            insertFirst(userId, attribution, recordedVia);
            return true;
        }));
    }

    /**
     * 유입 기록이 아직 없을 때만, 계정마다 한 줄만 둔다(V43). 활성 계정을 먼저 잡는 이유는 유입 기록과 같다 — 탈퇴가 이 표의
     * 줄을 지우므로 확인 없이 쓰면 파기한 기기 ID 가 되살아난다.
     */
    @Override
    public boolean recordAirbridgeDevice(UUID userId, String platform, String deviceUuid) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            if (!accountRows.lockActive(userId)) {
                return false;
            }
            entityManager.createQuery("""
                            insert into UserAirbridgeDeviceLookupEntity (userId, platform, deviceUuid)
                            select :userId, :platform, :deviceUuid
                            where not exists (select 1 from UserSignupAttributionEntity a where a.userId = :userId)
                            on conflict do nothing
                            """)
                    .setParameter("userId", userId)
                    .setParameter("platform", platform)
                    .setParameter("deviceUuid", deviceUuid)
                    .executeUpdate();
            return true;
        }));
    }

    /**
     * 처음 답만 남긴다 — {@code ON CONFLICT DO NOTHING}. 유입 광고 기록과 같은 이유로 활성 계정을 먼저 잡는다:
     * 탈퇴가 먼저면 쓰지 않는다. 탈퇴는 이 표의 행을 지운다.
     */
    @Override
    public boolean recordDiscoveryAnswer(UUID userId, DiscoveryAnswer answer) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            if (!accountRows.lockActive(userId)) {
                return false;
            }
            entityManager.createQuery("""
                            insert into UserDiscoveryAnswerEntity (userId, source, detail, otherText)
                            values (:userId, :source, :detail, :otherText)
                            on conflict (userId) do nothing
                            """)
                    .setParameter("userId", userId)
                    .setParameter("source", answer.source())
                    .setParameter("detail", answer.detail())
                    .setParameter("otherText", answer.otherText())
                    .executeUpdate();
            return true;
        }));
    }

    /**
     * 이관으로 닫힐 게스트의 유입 기록을 지운다. 회원이 게스트 뒤에 새로 가입한 계정인지 증명할 신호가 없으므로
     * 회원에게 옮기지 않는다. 기존 회원의 과거 가입 출처를 웹 재방문의 UTM으로 오염시키지 않는 쪽이 안전하다.
     */
    @Override
    public void discardTransferredGuest(UUID guestId) {
        entityManager.createQuery("delete from UserSignupAttributionEntity a where a.userId = :guestId")
                .setParameter("guestId", guestId)
                .executeUpdate();
        entityManager.createQuery("delete from UserAirbridgeDeviceLookupEntity l where l.userId = :guestId")
                .setParameter("guestId", guestId)
                .executeUpdate();
    }

    /** 가입 직후 답한 유입 경로도 회원에게 옮기지 않는다. */
    @Override
    public void discardTransferredGuestAnswer(UUID guestId) {
        entityManager.createQuery("delete from UserDiscoveryAnswerEntity a where a.userId = :guestId")
                .setParameter("guestId", guestId)
                .executeUpdate();
    }

    @Override
    public int deleteExpiredWebAttributions(Instant before) {
        return transaction.execute(status -> entityManager.createQuery("""
                        delete from UserSignupAttributionEntity a
                        where a.source = 'web_utm'
                          and a.recordedAt < :before
                        """)
                .setParameter("before", before)
                .executeUpdate());
    }

    /** 처음 온 값만 남는다. 이미 있으면 아무것도 바꾸지 않는다. */
    private void insertFirst(UUID userId, SignupAttribution attribution, String recordedVia) {
        entityManager.createQuery("""
                        insert into UserSignupAttributionEntity
                            (userId, source, platform, channel, medium, campaign, adGroup, adCreative, content, term,
                             subPublisher, recordedVia)
                        values
                            (:userId, :source, :platform, :channel, :medium, :campaign, :adGroup, :adCreative, :content,
                             :term, :subPublisher, :recordedVia)
                        on conflict (userId) do nothing
                        """)
                .setParameter("userId", userId)
                .setParameter("source", attribution.source())
                .setParameter("platform", attribution.platform())
                .setParameter("channel", attribution.channel())
                .setParameter("medium", attribution.medium())
                .setParameter("campaign", attribution.campaign())
                .setParameter("adGroup", attribution.adGroup())
                .setParameter("adCreative", attribution.adCreative())
                .setParameter("content", attribution.content())
                .setParameter("term", attribution.term())
                .setParameter("subPublisher", attribution.subPublisher())
                .setParameter("recordedVia", recordedVia)
                .executeUpdate();
    }
}
