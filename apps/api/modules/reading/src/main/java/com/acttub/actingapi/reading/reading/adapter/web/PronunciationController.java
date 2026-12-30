package com.acttub.actingapi.reading.reading.adapter.web;

import java.util.UUID;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.reading.reading.app.PronunciationReportRepository.ReportState;
import com.acttub.actingapi.reading.reading.app.PronunciationReportService;
import com.acttub.actingapi.platform.security.AccessGate;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 리딩 발음 보고서(SOMA-606, 실험). 허용 사용자에게만 열린다.
 *
 * <p>{@code {status, report, progress}} — status 는 not_ready(회차가 끝나지 않음)·queued·running·done·skipped(쓸 줄 없음)·failed.
 * report 는 done·skipped 일 때 보고서. progress 는 running 이고 일꾼이 진행을 적었을 때 {@code {done, total}}(채점 서비스에 보낼
 * 줄 가운데 끝낸 줄 수, SOMA-1171), 그 밖은 null.
 */
@RestController
@RequestMapping("/v2/reading")
@Access(AccessLevel.PROTECTED)
class PronunciationController {
    private final PronunciationReportService reports;
    private final AccessGate auth;
    private final ObjectMapper mapper;

    PronunciationController(PronunciationReportService reports, AccessGate auth, ObjectMapper mapper) {
        this.reports = reports;
        this.auth = auth;
        this.mapper = mapper;
    }

    @Schema(name = "PronunciationState", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record StateResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"not_ready", "queued", "running", "done", "skipped", "failed"}) String status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, type = "object",
                    description = "done·skipped 일 때 보고서. 안의 칸은 docs/specs/reading/pronunciation.md 가 정한다") Object report,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) ProgressResponse progress) {
    }

    @Schema(name = "PronunciationProgress", additionalProperties = Schema.AdditionalPropertiesValue.FALSE,
            description = "채점할 줄 가운데 끝낸 줄 수")
    record ProgressResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int done,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int total) {
    }

    @Operation(summary = "Get Reading Pronunciation", operationId = "reading_pronunciation_v2_reading_sessions__session_id__pronunciation_get", tags = "v2-reading",
            security = @SecurityRequirement(name = "HTTPBearer"),
            description = "리딩 회차의 발음 보고서와 채점 진행. 허용 사용자가 아니면 404 pronunciation_not_available.")
    @GetMapping("/sessions/{session_id}/pronunciation")
    StateResponse get(@PathVariable("session_id") UUID sessionId, HttpServletRequest request) throws JacksonException {
        UUID userId = auth.gatedUser(request).id();
        ReportState state = reports.find(userId, sessionId);
        var progress = state.progress();
        return new StateResponse(state.status(),
                state.resultJson() == null ? null : mapper.readTree(state.resultJson()),
                progress == null ? null : new ProgressResponse(progress.done(), progress.total()));
    }
}
