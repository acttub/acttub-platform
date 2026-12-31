package com.acttub.actingapi.account.profile;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.SignupUtm;
import com.acttub.actingapi.account.auth.SignupUtmRecorder;
import com.acttub.actingapi.account.profile.SignupAttributionRepository.Lookup;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 가입한 사람이 어디서 왔는지의 기록 셋({@code user_signup_attributions}·{@code user_airbridge_device_lookups}·
 * {@code user_discovery_answers}). 최초 유입 출처를 적는 문장은 앱의 설치 귀속과 웹의 광고 표시 값이 함께 쓴다.
 */
@Repository
class PostgresSignupAttributions
        implements SignupUtmRecorder, SignupAttributionOwnership, DiscoveryAnswerOwnership {

    private final SignupAttributionRepository records;
    private final TransactionTemplate transaction;
    private final ActiveAccountWrites active;

    PostgresSignupAttributions(
            SignupAttributionRepository records,
            PlatformTransactionManager transactionManager,
            ActiveAccountWrites active) {
        this.records = records;
        this.transaction = new TransactionTemplate(transactionManager);
        this.active = active;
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

    boolean recordSignupAttribution(UUID userId, SignupAttribution attribution, String recordedVia) {
        return active.run(userId, () -> insertFirst(userId, attribution, recordedVia));
    }

    private void insertFirst(UUID userId, SignupAttribution a, String recordedVia) {
        records.insertFirst(userId, a.source(), a.platform(), a.channel(), a.medium(), a.campaign(),
                a.adGroup(), a.adCreative(), a.content(), a.term(), a.subPublisher(), recordedVia);
    }

    boolean recordAirbridgeDevice(UUID userId, String platform, String deviceUuid) {
        return active.run(userId, () -> records.insertDevice(userId, platform, deviceUuid));
    }

    boolean recordDiscoveryAnswer(UUID userId, DiscoveryAnswer answer) {
        return active.run(userId, () ->
                records.insertAnswer(userId, answer.source(), answer.detail(), answer.otherText()));
    }

    @Override
    public void discardTransferredGuest(UUID guestId) {
        records.discardAttribution(guestId);
    }

    @Override
    public void discardTransferredGuestAnswer(UUID guestId) {
        records.deleteAnswer(guestId);
    }

    int deleteExpiredWebAttributions(Instant before) {
        return transaction.execute(status -> records.deleteExpiredWebAttributions(before));
    }

    @Transactional(readOnly = true)
    public List<Lookup> due(Instant now, int limit) {
        return List.copyOf(records.due(now, Limit.of(limit)));
    }

    @Transactional(readOnly = true)
    public boolean hasAttribution(UUID userId) {
        return records.attributionOf(userId) != null;
    }

    void deleteLookup(UUID userId) {
        transaction.executeWithoutResult(status -> records.deleteLookup(userId));
    }

    void retryAt(UUID userId, Instant nextAttemptAt) {
        transaction.executeWithoutResult(status -> records.retryAt(userId, nextAttemptAt));
    }
}
