package com.acttub.actingapi.content.admin.adapter.web;

import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.bounded;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.parseActors;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.privateNoStore;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.queryError;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.content.admin.app.AdminMetrics.AdminFeedbackPage;
import com.acttub.actingapi.content.admin.app.AdminService;
import com.acttub.actingapi.content.support.app.SupportInquiryRules;
import com.acttub.actingapi.content.support.app.SupportInquiryService;
import com.acttub.actingapi.content.support.app.SupportInquiryStore.Inquiry;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.web.ApiValidationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/** 설문·평가와 웹 문의를 읽는 운영 경로. */
@RestController
@RequestMapping("/v2/admin")
@ConditionalOnExpression(AdminService.ENABLED_WHEN)
@Access(AccessLevel.OPERATOR)
class AdminFeedbackController {
    private static final int MAX_FEEDBACK = 100;

    private final AdminService admin;
    private final SupportInquiryService supportInquiries;

    AdminFeedbackController(AdminService admin, SupportInquiryService supportInquiries) {
        this.admin = admin;
        this.supportInquiries = supportInquiries;
    }

    @Operation(
            summary = "Feedback",
            description = """
                    이탈 설문과 연습 노트 평가, 리딩 회차 평가를 최신순으로 합쳐 읽는다. 기본적으로 팀 이메일과
                    exclude_actors 가 가리키는 배우는 제외한다. include_team=true 면 팀 테스트도 함께 보되
                    is_team 으로 표시한다. 연락처·원본 user id·이메일은 응답하지 않는다. 리딩 평가는 회차 id만
                    싣고 대본·대사는 /v2/admin/reading-sessions/{id} 에서만 읽는다.""",
            operationId = "feedback_v2_admin_feedback_get",
            tags = "admin")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = AdminFeedbackPage.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @GetMapping("/feedback")
    AdminFeedbackPage feedback(
            @Parameter(schema = @Schema(
                    type = "integer",
                    minimum = "1",
                    maximum = "100",
                    exclusiveMinimum = false,
                    exclusiveMaximum = false,
                    defaultValue = "50"))
            @RequestParam(name = "limit", defaultValue = "50") String rawLimit,
            @Parameter(description = "팀으로 볼 배우 가명(8자리 16진)을 쉼표로", schema = @Schema(type = "string"))
            @RequestParam(name = "exclude_actors", required = false) String rawExcludeActors,
            @Parameter(schema = @Schema(type = "boolean", defaultValue = "false"))
            @RequestParam(name = "include_team", defaultValue = "false") String rawIncludeTeam) {
        int limit = bounded(rawLimit, "limit", MAX_FEEDBACK);
        return admin.feedback(limit, parseActors(rawExcludeActors), parseBoolean(rawIncludeTeam));
    }

    private static boolean parseBoolean(String raw) {
        String normalized = raw.strip().toLowerCase(Locale.ROOT);
        if ("true".equals(normalized)) {
            return true;
        }
        if ("false".equals(normalized)) {
            return false;
        }
        throw queryError("bool_parsing", "include_team", "Input should be a valid boolean, unable to interpret input",
                raw, null);
    }

    @Schema(name = "AdminSupportInquiry", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record SupportInquiryRow(@NotNull UUID id, @NotNull String category, @NotNull String email, @NotNull String body,
            @Schema(nullable = true) UUID userId, @Schema(nullable = true) String client,
            @NotNull @Schema(allowableValues = {"open", "closed"}) String status,
            @NotNull Instant createdAt) {
        static SupportInquiryRow of(Inquiry row) {
            return new SupportInquiryRow(row.id(), row.category(), row.email(), row.body(), row.userId(),
                    row.client(), row.status(), row.createdAt());
        }
    }

    @Schema(name = "AdminSupportInquiryPage", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record SupportInquiryPage(@NotNull List<SupportInquiryRow> inquiries) { }

    @GetMapping("/support/inquiries")
    @Operation(summary = "List Support Inquiries", operationId = "list_support_inquiries_v2_admin_support_inquiries_get",
            tags = "admin",
            description = "웹 문의를 새것부터 낸다. status(open·closed)로 거르고 limit 은 1~200(기본 50)이다.")
    ResponseEntity<SupportInquiryPage> supportInquiries(
            @RequestParam(required = false) String status,
            @Parameter(schema = @Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"))
            @RequestParam(name = "limit", defaultValue = "50") String rawLimit) {
        int limit = bounded(rawLimit, "limit", SupportInquiryRules.ADMIN_MAX_LIMIT);
        String filter = status == null || status.isBlank() ? null : status.strip();
        if (filter != null && !SupportInquiryRules.STATUSES.contains(filter)) {
            throw queryError("literal_error", "status", "Input should be 'open' or 'closed'", status,
                    Map.of("expected", "'open' or 'closed'"));
        }
        return privateNoStore(new SupportInquiryPage(
                supportInquiries.list(filter, limit).stream().map(SupportInquiryRow::of).toList()));
    }

    @Schema(name = "AdminSupportInquiryStatus", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record SupportInquiryStatus(@NotNull @Schema(allowableValues = {"open", "closed"}) String status) { }

    @PatchMapping("/support/inquiries/{id}")
    @Operation(summary = "Set Support Inquiry Status", operationId = "set_support_inquiry_status_v2_admin_support_inquiries__id__patch",
            tags = "admin",
            description = "운영자가 답한 문의를 closed 로 닫는다. 잘못 닫았으면 open 으로 되돌린다. 같은 값이면 그대로다. 없는 문의는 404 "
                    + "support_inquiry_not_found.")
    SupportInquiryRow setSupportInquiryStatus(
            @PathVariable UUID id,
            @Valid @RequestBody SupportInquiryStatus body) {
        if (!SupportInquiryRules.STATUSES.contains(body.status())) {
            throw ApiValidationException.valueError(List.of("body", "status"), "Value error, status must be 'open' or 'closed'",
                    body.status());
        }
        return SupportInquiryRow.of(supportInquiries.setStatus(id, body.status()));
    }
}
