package com.acttub.actingapi.content.admin.adapter.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AppleTransferService;
import com.acttub.actingapi.content.admin.app.AdminService;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.web.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * 애플 팀 이전(SOMA-1245)을 운영자가 한 묶음씩 돌리는 자리. 규칙은 account 의 {@link AppleTransferService} 에 있고, 여기는
 * 다른 운영 경로와 같은 토큰 조건({@code ADMIN_OPS_TOKEN}, 없으면 경로째 없다)만 진다. account 모듈은 그 조건을 볼 수 없어
 * 경로를 이 모듈에 둔다(ops 구독 화면이 billing 에서 같은 조건을 지는 것과 같다).
 *
 * <p>{@code dry_run} 은 빠뜨릴 수 없다 — true 면 대상 수만 세고 애플을 부르지 않는다. 웹 프록시가 60초에 끊으므로 한 번에
 * {@code limit}(기본 50, 최대 200)개만 하고, 응답의 {@code next_after} 를 다음 요청의 {@code after} 로 넘긴다.
 */
@RestController
@RequestMapping("/v2/admin/apple-transfer")
@ConditionalOnExpression(AdminService.ENABLED_WHEN)
@Access(AccessLevel.OUTSIDE_GATE)
class AppleTransferAdminController {
    private static final int DEFAULT_LIMIT = 50;

    private final AppleTransferService transfers;
    private final byte[] expectedAuthorization;

    AppleTransferAdminController(AppleTransferService transfers, @Value("${ADMIN_OPS_TOKEN}") String adminToken) {
        this.transfers = transfers;
        this.expectedAuthorization = ("Bearer " + adminToken).getBytes(StandardCharsets.UTF_8);
    }

    @Schema(name = "AdminAppleTransferRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record RunRequest(
            @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Boolean dryRun,
            @Min(1) @Max(200) @Schema(nullable = true, description = "기본 50") Integer limit,
            @Schema(nullable = true, description = "앞 응답의 next_after") UUID after) {
    }

    @Schema(name = "AdminAppleTransferRun", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record RunResponse(boolean dryRun, long targets, int processed, int succeeded, int skipped, int conflicts,
            Map<String, Integer> failures, @Schema(nullable = true) UUID nextAfter) {
        static RunResponse of(AppleTransferService.Run run) {
            return new RunResponse(run.dryRun(), run.targets(), run.processed(), run.succeeded(), run.skipped(),
                    run.conflicts(), run.failures(), run.nextAfter());
        }
    }

    @Operation(summary = "Issue Apple Transfer Subs", operationId = "issue_apple_transfer_subs_v2_admin_apple_transfer_transfer_subs_post",
            tags = "admin", description = "보내는 팀 키(APPLE_MIGRATION_SOURCE_*)로 애플 신원마다 이전용 ID 를 받아 둔다. "
                    + "APPLE_* 를 받는 팀 값으로 바꾸기 전에 돈다. 이미 받은 신원은 건너뛴다.")
    @PostMapping("/transfer-subs")
    ResponseEntity<RunResponse> issueTransferSubs(
            @Valid @RequestBody RunRequest body,
            @RequestHeader(name = "authorization", defaultValue = "") String authorization) {
        requireToken(authorization);
        return noStore(transfers.issueTransferSubs(body.dryRun(), body.after(), limit(body)));
    }

    @Operation(summary = "Exchange Apple New Subs", operationId = "exchange_apple_new_subs_v2_admin_apple_transfer_new_subs_post",
            tags = "admin", description = "받는 팀 키(바꾼 뒤의 APPLE_*)로 이전용 ID 를 받는 팀의 sub 로 바꿔 신원을 갈아 끼운다. "
                    + "이미 바꾼 신원은 건너뛰고, 새 sub 가 다른 신원에 있으면 덮지 않고 conflicts 로 센다.")
    @PostMapping("/new-subs")
    ResponseEntity<RunResponse> exchangeNewSubs(
            @Valid @RequestBody RunRequest body,
            @RequestHeader(name = "authorization", defaultValue = "") String authorization) {
        requireToken(authorization);
        return noStore(transfers.exchangeNewSubs(body.dryRun(), body.after(), limit(body)));
    }

    private static int limit(RunRequest body) {
        return body.limit() == null ? DEFAULT_LIMIT : body.limit();
    }

    private static ResponseEntity<RunResponse> noStore(AppleTransferService.Run run) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, no-store").body(RunResponse.of(run));
    }

    private void requireToken(String authorization) {
        byte[] actual = authorization.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(actual, expectedAuthorization)) {
            throw new ApiException(401, "Unauthorized");
        }
    }
}
