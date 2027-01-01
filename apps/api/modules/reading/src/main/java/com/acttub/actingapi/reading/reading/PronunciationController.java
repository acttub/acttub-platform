package com.acttub.actingapi.reading.reading;

import java.util.UUID;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.reading.reading.PronunciationReports.ReportState;
import com.acttub.actingapi.platform.security.AccessGate;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "v2-reading")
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

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record PronunciationState(
            @Schema(allowableValues = {"not_ready", "queued", "running", "done", "skipped", "failed"}) String status,
            @Schema(nullable = true, type = "object",
                    description = "done·skipped 일 때 보고서. 안의 칸은 docs/specs/reading/pronunciation.md 가 정한다")
            Object report,
            @Schema(nullable = true) PronunciationProgress progress) {
    }

    @Schema(description = "채점할 줄 가운데 끝낸 줄 수")
    record PronunciationProgress(int done, int total) {
    }

    @Operation(summary = "Get Reading Pronunciation",
            description = "리딩 회차의 발음 보고서와 채점 진행. 허용 사용자가 아니면 404 pronunciation_not_available.")
    @ApiResponse(responseCode = "200", description = "OK")
    @GetMapping("/sessions/{session_id}/pronunciation")
    PronunciationState readingPronunciation(
            @PathVariable("session_id") UUID sessionId,
            HttpServletRequest request) throws JacksonException {
        UUID userId = auth.gatedUser(request).id();
        ReportState state = reports.find(userId, sessionId);
        var progress = state.progress();
        return new PronunciationState(state.status(),
                state.resultJson() == null ? null : mapper.readTree(state.resultJson()),
                progress == null ? null : new PronunciationProgress(progress.done(), progress.total()));
    }
}
