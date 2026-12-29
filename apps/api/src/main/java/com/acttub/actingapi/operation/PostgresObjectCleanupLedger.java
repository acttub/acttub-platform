package com.acttub.actingapi.operation;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;

import com.acttub.actingapi.account.auth.app.ProviderDisconnectCleanup;
import com.acttub.actingapi.account.portfolio.app.PortfolioPhotoCleanup;
import com.acttub.actingapi.account.profile.app.AccountCleanupLedger;
import com.acttub.actingapi.billing.billing.app.RevenueCatCustomerCleanup;
import com.acttub.actingapi.community.community.app.CommunityImageCleanup;
import com.acttub.actingapi.library.video.app.VideoObjectCleanup;
import com.acttub.actingapi.platform.schema.AccountCleanupKind;
import com.acttub.actingapi.platform.security.AccountSecrets;
import com.acttub.actingapi.reading.reading.app.ReadingRecordingCleanup;
import com.acttub.actingapi.reading.reading.app.script.ScriptFileCleanup;
import tools.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * 정리 장부({@code account_cleanup_operations})에 행을 올리는 한 자리. 탈퇴·3년 파기·사진 교체(프로필)와
 * 사진 삭제(포트폴리오), 게시판 글 사진 삭제(뗀 사진·지운 글·붙지 않은 올리기), 리딩 녹음 객체 삭제(대본·회차 삭제), 대본 원본 파일 삭제, 영상 삭제·파일만 파기·만료된 미확정 업로드(보관함)가
 * 같은 문장을 쓴다.
 *
 * <p>⚠ <b>트랜잭션을 열지 않는다.</b> 키를 덮거나 행을 지우는 쪽의 트랜잭션에 참여해야 한다 — 따로
 * 커밋되면 "키는 사라졌는데 장부에는 없는" 객체가 다시 생긴다. 부르는 쪽에 트랜잭션이 없으면
 * {@code executeUpdate} 가 거절한다.
 */
@Repository
class PostgresObjectCleanupLedger
        implements PortfolioPhotoCleanup, ReadingRecordingCleanup, VideoObjectCleanup, ScriptFileCleanup,
        CommunityImageCleanup, ProviderDisconnectCleanup, RevenueCatCustomerCleanup, AccountCleanupLedger {
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    private final EntityManager entityManager;
    private final AccountSecrets secrets;
    private final AccountCleanup cleanup;
    private final Executor background;

    PostgresObjectCleanupLedger(EntityManager entityManager, AccountSecrets secrets, AccountCleanup cleanup,
            @Qualifier("cleanupBackground") Executor background) {
        this.entityManager = entityManager;
        this.secrets = secrets;
        this.cleanup = cleanup;
        this.background = background;
    }

    @Override
    public UUID schedule(UUID userId, List<String> objectKeys, Instant now, Instant notBefore) {
        return enqueue(userId, "object_delete", secrets.encrypt(json(objectKeys)), now, notBefore);
    }

    /** 포트폴리오와 게시판 사진이 같은 것을 쓴다. */
    @Override
    public List<UUID> scheduleTwice(UUID userId, List<String> objectKeys, Instant now, Instant addressExpiresAt) {
        return AccountCleanupLedger.super.scheduleTwice(userId, objectKeys, now, addressExpiresAt);
    }

    /** 리딩 녹음 객체. 올리기 주소가 없는 객체라(서버 경유 저장) 바로 지워도 된다. */
    @Override
    public UUID schedule(UUID userId, List<String> objectKeys, Instant now) {
        return enqueue(userId, "reading_recording_delete", secrets.encrypt(json(objectKeys)), now, now);
    }

    /** 영상 객체. 올리기 주소가 아직 살아 있으면 그 시한 뒤에 지운다(practice.record). */
    @Override
    public UUID scheduleObjectDelete(UUID userId, List<String> objectKeys, Instant now, Instant notBefore) {
        return schedule(userId, objectKeys, now, notBefore);
    }

    /** 집을 때 시도 횟수가 오르므로 0인 것은 아직 아무도 지우지 않았다. */
    @Override
    public boolean cancelObjectDelete(UUID operationId) {
        return entityManager.createQuery(
                        "delete from AccountCleanupOperationEntity o where o.id = :id and o.attemptCount = 0")
                .setParameter("id", operationId)
                .executeUpdate() == 1;
    }

    @Override
    public void attemptObjectDelete(List<UUID> operationIds) {
        attempt(operationIds);
    }

    /** 바깥 저장소를 기다리지 않는다. 서버가 그사이 꺼져도 장부에 남아 다음 차례({@link #runDue})가 지운다. */
    @Override
    public void attempt(List<UUID> operationIds) {
        if (!operationIds.isEmpty()) {
            background.execute(() -> cleanup.attempt(operationIds));
        }
    }

    @Override
    public int runDue() {
        return cleanup.runDue();
    }

    /** 제공자 해제. 바로 시도해도 된다. */
    @Override
    public UUID enqueue(UUID userId, String kind, String payloadEncrypted, Instant now) {
        return enqueue(userId, kind, payloadEncrypted, now, now);
    }

    /** RevenueCat 고객 삭제. 바로 시도해도 된다. */
    @Override
    public UUID enqueueCustomerDeletion(UUID userId, String appUserIdEncrypted, Instant now) {
        return enqueue(userId, "revenuecat_delete", appUserIdEncrypted, now, now);
    }

    /** @param payloadEncrypted 이미 암호문이다. 평문을 넣지 않는다 */
    UUID enqueue(UUID userId, String kind, String payloadEncrypted, Instant now, Instant notBefore) {
        UUID id = UUID.randomUUID();
        Instant firstAttempt = notBefore.isAfter(now) ? notBefore : now;
        entityManager.createQuery("""
                        insert into AccountCleanupOperationEntity
                            (id, userId, kind, payloadEncrypted, nextAttemptAt, expiresAt, createdAt, updatedAt)
                        values (:id, :userId, :kind, :payload, :firstAttempt, :expiresAt, :now, :now)
                        """)
                .setParameter("id", id)
                .setParameter("userId", userId)
                .setParameter("kind", kind(kind))
                .setParameter("payload", payloadEncrypted)
                .setParameter("firstAttempt", firstAttempt)
                .setParameter("now", now)
                .setParameter("expiresAt", firstAttempt.plus(AccountCleanupRepository.RETRY_WINDOW))
                .executeUpdate();
        return id;
    }

    private static AccountCleanupKind kind(String dbValue) {
        return Arrays.stream(AccountCleanupKind.values())
                .filter(kind -> kind.dbValue().equals(dbValue))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown cleanup kind: " + dbValue));
    }

    private static String json(List<String> values) {
        try {
            return JSON.writeValueAsString(values);
        } catch (Exception failure) {
            throw new IllegalStateException("failed to write object keys", failure);
        }
    }
}
