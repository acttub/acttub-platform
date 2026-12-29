package com.acttub.actingapi.operation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.acttub.actingapi.integration.oidc.AppleTokenClient;
import com.acttub.actingapi.integration.oidc.KakaoUserClient;
import com.acttub.actingapi.integration.oidc.NaverTokenClient;
import com.acttub.actingapi.integration.revenuecat.RevenueCatCustomerClient;
import com.acttub.actingapi.platform.web.NoCredentialsError;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.operation.AccountCleanupRepository.Abandoned;
import com.acttub.actingapi.operation.AccountCleanupRepository.CleanupOperation;
import com.acttub.actingapi.operation.AccountCleanupRepository.Overdue;
import com.acttub.actingapi.platform.security.AccountSecrets;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 탈퇴 트랜잭션 밖에서 하는 정리 — 저장소의 객체 삭제와 제공자 쪽 연결 해제, RevenueCat 고객 삭제(SOMA-818).
 *
 * <p><b>여기서 난 실패는 탈퇴를 되돌리지 않는다.</b> 탈퇴는 이미 끝났고, 실패한 정리는 장부에 남아
 * 다시 시도된다. 간격은 5분에서 시작해 두 배씩 늘고 12시간에서 멈춘다. 성공하면 행을 값과 함께 지운다.
 * 7일이 지나면 종류가 가른다: <b>제공자 해제</b>는 포기하고 값과 함께 지우고(해제에 쓸 값을 그보다 오래 들고
 * 있지 않는다), <b>객체 삭제</b>(영상·사진·리딩 녹음)는 성공할 때까지 키를 지우지 않고 계속 시도하되 7일
 * 연속 실패면 운영자에게 알린다 — 사람이 복구할 대상이다(specs/reading 「리딩 자료의 이관·삭제·탈퇴」).
 *
 * <p>실패는 조용히 묻지 않는다. 시도가 실패할 때마다 보고하고(같은 자리·같은 예외의 반복은 보고기가
 * 10분 동안 억제한다, ADR-025), 애플 폐기는 App Store 필수라 <b>7일 뒤에도 실패면 따로 알린다.</b> RevenueCat 고객 삭제도
 * 처리방침이 약속한 파기라 7일 뒤에도 실패면 따로 알린다.
 *
 * <p>값(토큰·회원번호·객체 키)은 로그에도 보고에도 싣지 않는다. 남기는 것은 실패의 종류뿐이다.
 */
@Service
public class AccountCleanup {
    /** 집은 워커가 죽었을 때 다른 워커가 다시 집기까지의 시간. 바깥 호출의 시간 제한보다 넉넉하다. */
    static final Duration LEASE = Duration.ofMinutes(10);

    private static final Duration FIRST_RETRY = Duration.ofMinutes(5);
    private static final Duration LONGEST_RETRY = Duration.ofHours(12);
    private static final int BATCH = 20;
    /** 한 번에 시도하는 수의 상한. 바깥 호출을 하나씩 하므로 다 비울 때까지 돌면 예약 작업이 함께 쓰는 스레드를 붙잡는다. */
    private static final int MAX_PER_RUN = 200;
    /** 한 정리가 함께 지우는 객체 수. 다른 저장소 호출이 쓸 연결이 남는다. */
    static final int DELETES = 8;
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    private final AccountCleanupRepository operations;
    /** 저장소 빈이 없는 기동 형태가 있다. 그때 객체 삭제는 실패로 남아 다시 시도된다. */
    private final Optional<ObjectStorage> storage;
    private final AppleTokenClient apple;
    private final KakaoUserClient kakao;
    private final NaverTokenClient naver;
    private final RevenueCatCustomerClient revenueCat;
    private final AccountSecrets secrets;
    private final FailureReporter failureReporter;
    private final Clock clock;

    public AccountCleanup(
            AccountCleanupRepository operations,
            Optional<ObjectStorage> storage,
            AppleTokenClient apple,
            KakaoUserClient kakao,
            NaverTokenClient naver,
            RevenueCatCustomerClient revenueCat,
            AccountSecrets secrets,
            FailureReporter failureReporter,
            Clock clock) {
        this.operations = operations;
        this.storage = storage;
        this.apple = apple;
        this.kakao = kakao;
        this.naver = naver;
        this.revenueCat = revenueCat;
        this.secrets = secrets;
        this.failureReporter = failureReporter;
        this.clock = clock;
    }

    /** 탈퇴가 방금 올린 정리를 바로 한 번 시도한다. 어떤 실패도 밖으로 나가지 않는다. */
    public void attempt(List<UUID> operationIds) {
        try {
            operations.claim(operationIds, clock.instant(), LEASE).forEach(this::run);
        } catch (RuntimeException failure) {
            failureReporter.report(failure, new FailureContext("AccountCleanup.attempt"));
        }
    }

    /**
     * 때가 된 정리를 {@value #MAX_PER_RUN}건까지 다시 시도하고, 기한이 지난 것을 치운다. 정해진 간격으로 돌고 남은 것은 다음 차례에 한다.
     *
     * @return 이번에 시도한 정리의 수
     */
    public int runDue() {
        Instant now = clock.instant();
        operations.removeExpired(now).forEach(this::abandoned);
        operations.deferOverdueObjectDeletes(now).forEach(this::overdue);
        int attempted = 0;
        List<CleanupOperation> claimed;
        do {
            claimed = operations.claimDue(now, BATCH, LEASE);
            claimed.forEach(this::run);
            attempted += claimed.size();
        } while (claimed.size() == BATCH && attempted < MAX_PER_RUN);
        return attempted;
    }

    private void run(CleanupOperation operation) {
        try {
            String payload = secrets.decrypt(operation.payloadEncrypted());
            switch (operation.kind()) {
                // 리딩 녹음 객체도 같은 저장소의 객체 키 목록이다(reading.recording).
                case "object_delete", "reading_recording_delete" -> deleteObjects(payload);
                case "apple_revoke" -> apple.revoke(payload);
                case "kakao_unlink" -> kakao.unlink(payload);
                case "naver_revoke" -> naver.revoke(payload);
                // 값은 app_user_id(우리 user id)다. 이미 없는 고객(404)은 성공으로 돌아온다.
                case "revenuecat_delete" -> revenueCat.delete(payload);
                default -> throw new IllegalStateException("unknown cleanup kind: " + operation.kind());
            }
            operations.succeeded(operation.id());
        } catch (RuntimeException failure) {
            Instant now = clock.instant();
            operations.failed(
                    operation.id(),
                    failure.getClass().getSimpleName(),
                    now.plus(retryDelay(operation.attemptCount())),
                    now);
            failureReporter.report(
                    failure, new FailureContext("AccountCleanup." + operation.kind(), operation.id()));
        }
    }

    /**
     * 이미 없는 객체를 지우는 것은 실패가 아니다(S3 의 삭제는 멱등이다). 하나가 실패해도 나머지는 지우고, 실패가 하나라도 있으면 첫 실패를
     * 던져 다음 시도가 남은 것을 지운다.
     *
     * <p>한 번에 여러 키를 받는 호출(DeleteObjects)은 쓰지 않는다 — 그 호출에 늘 붙는 검사값을 S3 호환 저장소가 받는지 확인되지 않았고,
     * 거절되면 파일이 남는다.
     */
    private void deleteObjects(String payload) {
        List<String> keys;
        try {
            keys = JSON.readValue(payload, new TypeReference<List<String>>() { });
        } catch (Exception unreadable) {
            throw new IllegalStateException("object_delete payload is not a key list");
        }
        ObjectStorage objects = storage.orElseThrow(() -> new NoCredentialsError("storage is not configured"));
        List<Future<?>> deletes = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(DELETES, Thread.ofVirtual().factory())) {
            keys.forEach(key -> deletes.add(pool.submit(() -> objects.delete(key))));
        }
        deletes.stream().filter(delete -> delete.state() == Future.State.FAILED).findFirst().ifPresent(failed -> {
            throw failed.exceptionNow() instanceof RuntimeException failure ? failure
                    : new IllegalStateException(failed.exceptionNow());
        });
    }

    private void abandoned(Abandoned operation) {
        if ("revenuecat_delete".equals(operation.kind())) {
            failureReporter.report(
                    new RevenueCatDeletionAbandoned(operation.attemptCount(), operation.lastError()),
                    FailureKind.EXTERNAL,
                    new FailureContext("AccountCleanup.revenueCatDeletionAbandoned", operation.id()));
            return;
        }
        if (!"apple_revoke".equals(operation.kind())) {
            return;
        }
        failureReporter.report(
                new AppleRevocationAbandoned(operation.attemptCount(), operation.lastError()),
                FailureKind.EXTERNAL,
                new FailureContext("AccountCleanup.appleRevocationAbandoned", operation.id()));
    }

    /** 객체 삭제가 7일 동안 실패했다. 키는 장부에 남아 있고 시도는 계속되지만 사람이 봐야 한다 — 일주일마다 다시 알린다. */
    private void overdue(Overdue operation) {
        failureReporter.report(
                new ObjectDeletionOverdue(operation.kind(), operation.attemptCount(), operation.lastError()),
                FailureKind.EXTERNAL,
                new FailureContext("AccountCleanup.objectDeletionOverdue", operation.id()));
    }

    static Duration retryDelay(int attemptCount) {
        Duration delay = FIRST_RETRY;
        for (int i = 1; i < attemptCount && delay.compareTo(LONGEST_RETRY) < 0; i++) {
            delay = delay.multipliedBy(2);
        }
        return delay.compareTo(LONGEST_RETRY) > 0 ? LONGEST_RETRY : delay;
    }

    /**
     * 애플 토큰 폐기를 7일 동안 성공하지 못하고 포기했다. 폐기는 App Store 필수라 사람이 봐야 한다 —
     * 토큰은 이미 지워졌으므로 애플 쪽 연결은 사용자가 기기 설정에서 끊는 길만 남는다.
     */
    public static final class AppleRevocationAbandoned extends RuntimeException {
        AppleRevocationAbandoned(int attempts, String lastError) {
            super("apple token revocation abandoned after " + attempts + " attempts; last error: " + lastError);
        }
    }

    /**
     * RevenueCat 고객 삭제를 7일 동안 성공하지 못하고 포기했다(SOMA-818). 처리방침이 약속한 파기라 사람이 봐야 한다 — 대개 비밀
     * 키·스위치 설정 문제다(마지막 오류에 남는다). 사용자 ID 는 싣지 않는다.
     */
    public static final class RevenueCatDeletionAbandoned extends RuntimeException {
        RevenueCatDeletionAbandoned(int attempts, String lastError) {
            super("revenuecat customer deletion abandoned after " + attempts + " attempts; last error: " + lastError);
        }
    }

    /**
     * 객체 삭제(영상·사진·리딩 녹음)를 7일 동안 성공하지 못했다. 키는 장부에 그대로 있고 시도는 계속된다 —
     * 저장소 쪽을 사람이 봐야 한다. 객체 키는 싣지 않는다.
     */
    public static final class ObjectDeletionOverdue extends RuntimeException {
        ObjectDeletionOverdue(String kind, int attempts, String lastError) {
            super(kind + " still failing after " + attempts + " attempts over the retry window; last error: " + lastError);
        }
    }
}
