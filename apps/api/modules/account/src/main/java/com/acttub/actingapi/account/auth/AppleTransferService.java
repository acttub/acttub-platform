package com.acttub.actingapi.account.auth;

import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;

import com.acttub.actingapi.account.auth.PostgresAppleTransferRecords.Outcome;
import com.acttub.actingapi.account.auth.UserIdentityJpaRepository.Target;
import com.acttub.actingapi.integration.oidc.AppleMigrationRejected;
import com.acttub.actingapi.integration.oidc.AppleProviderVerifier;
import com.acttub.actingapi.integration.oidc.AppleUserMigrationClient;
import com.acttub.actingapi.integration.oidc.ProviderConfigurationError;
import com.acttub.actingapi.integration.oidc.ProviderUnavailable;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 애플 팀 이전(SOMA-1245)의 두 작업. 운영자가 승인한 뒤 관리자 경로로 한 묶음씩 부른다.
 *
 * <ol>
 *   <li>{@link #issueTransferSubs 이전용 ID 받기} — 보내는 팀 키로 애플 신원마다 transfer_sub 를 받아 둔다. 앱 이전 수락 뒤,
 *       {@code APPLE_*} 를 받는 팀 값으로 바꾸기 <b>전에</b> 돈다.
 *   <li>{@link #exchangeNewSubs 새 ID 로 바꾸기} — 받는 팀 키로 transfer_sub 를 받는 팀의 sub 로 바꿔 제공자 ID 를 갈아 끼운다.
 *       {@code APPLE_*} 를 바꾼 <b>뒤에</b> 돈다.
 * </ol>
 *
 * <p>두 작업 모두 다시 불러도 안전하다 — 끝난 행은 대상에서 빠진다. 애플이 거절한 행은 대상에 남아 처음부터 다시 부르면 다시
 * 시도한다. 사용자별 거절은 예상된 거절이라 사유별로 세기만 하고, 애플의 무응답은 세고 보고한다(ADR-025). 키 설정이 없거나
 * 애플이 우리 자격을 거절하면 그 묶음을 503 으로 멈춘다 — 그때까지 남긴 행은 그대로다.
 */
@Service
public class AppleTransferService {
    private static final Logger log = LoggerFactory.getLogger(AppleTransferService.class);
    static final String APPLE_UNAVAILABLE = "apple_unavailable";

    private final PostgresAppleTransferRecords records;
    private final AppleUserMigrationClient apple;
    private final FailureReporter failureReporter;
    private final Clock clock;
    private final String clientId;

    public AppleTransferService(
            PostgresAppleTransferRecords records,
            AppleUserMigrationClient apple,
            FailureReporter failureReporter,
            Clock clock,
            @Value("${APPLE_OAUTH_CLIENT_ID:" + AppleProviderVerifier.DEFAULT_CLIENT_ID + "}") String clientIds) {
        this.records = records;
        this.apple = apple;
        this.failureReporter = failureReporter;
        this.clock = clock;
        // 옮긴 앱의 Client ID. 여러 값이면 첫 값이 앱이다(로그인 검증의 aud 목록과 같은 설정).
        this.clientId = Arrays.stream(clientIds.split(",")).map(String::strip).filter(s -> !s.isEmpty())
                .findFirst().orElse(AppleProviderVerifier.DEFAULT_CLIENT_ID);
    }

    /** 이전용 ID 받기. {@code dryRun} 이면 대상 수만 센다. */
    public Run issueTransferSubs(boolean dryRun, UUID after, int limit) {
        long targets = records.countWithoutTransferSub();
        if (dryRun) {
            return Run.dryRun(targets);
        }
        return run("transfer_sub", targets, records.withoutTransferSub(after, limit), limit,
                target -> {
                    String transferSub = apple.transferSub(target.value(), clientId);
                    return records.storeTransferSub(target.identityId(), target.value(), transferSub);
                });
    }

    /** 새 ID 로 바꾸기. {@code dryRun} 이면 대상 수만 센다. */
    public Run exchangeNewSubs(boolean dryRun, UUID after, int limit) {
        long targets = records.countAwaitingNewSub();
        if (dryRun) {
            return Run.dryRun(targets);
        }
        return run("new_sub", targets, records.awaitingNewSub(after, limit), limit,
                target -> {
                    String newSub = apple.newSub(target.value(), clientId);
                    return records.applyNewSub(target.identityId(), target.value(), newSub, clock.instant());
                });
    }

    private Run run(String job, long targets, List<Target> batch, int limit,
            Function<Target, Outcome> step) {
        int succeeded = 0;
        int skipped = 0;
        int conflicts = 0;
        Map<String, Integer> failures = new TreeMap<>();
        for (Target target : batch) {
            Outcome outcome;
            try {
                outcome = step.apply(target);
            } catch (AppleMigrationRejected rejected) {
                failures.merge(rejected.reason(), 1, Integer::sum);
                continue;
            } catch (ProviderUnavailable unavailable) {
                failures.merge(APPLE_UNAVAILABLE, 1, Integer::sum);
                failureReporter.report(unavailable, new FailureContext("AppleTransferService." + job));
                continue;
            } catch (ProviderConfigurationError misconfigured) {
                log.warn("apple transfer {} stopped: targets={} succeeded={} skipped={} conflicts={} failures={}",
                        job, targets, succeeded, skipped, conflicts, failures);
                throw ApiException.unexpected(503, "provider_not_configured", misconfigured);
            }
            switch (outcome) {
                case APPLIED -> succeeded++;
                case SKIPPED -> skipped++;
                case CONFLICT -> conflicts++;
            }
        }
        UUID nextAfter = batch.size() == limit ? batch.getLast().identityId() : null;
        Run result = new Run(false, targets, batch.size(), succeeded, skipped, conflicts, failures, nextAfter);
        log.info("apple transfer {}: targets={} processed={} succeeded={} skipped={} conflicts={} failures={}",
                job, targets, result.processed(), succeeded, skipped, conflicts, failures);
        return result;
    }

    /**
     * 한 묶음의 결과. 사람을 가리키는 값(sub·이전용 ID·user id)은 싣지 않는다.
     *
     * @param targets 이 묶음 전에 남아 있던 대상 수
     * @param conflicts 덮어쓰지 않은 충돌(교환: 새 sub 가 이미 다른 신원에 있다)
     * @param failures 애플이 거절했거나 답하지 않은 건수, 사유별
     * @param nextAfter 다음 묶음의 커서. 마지막 묶음이면 {@code null}
     */
    public record Run(boolean dryRun, long targets, int processed, int succeeded, int skipped, int conflicts,
            Map<String, Integer> failures, UUID nextAfter) {
        static Run dryRun(long targets) {
            return new Run(true, targets, 0, 0, 0, 0, Map.of(), null);
        }
    }
}
