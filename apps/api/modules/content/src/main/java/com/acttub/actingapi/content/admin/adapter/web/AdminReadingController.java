package com.acttub.actingapi.content.admin.adapter.web;

import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.bounded;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.parseActors;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.privateNoStore;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.queryError;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.content.admin.app.AdminMetrics.AdminReadingPlayback;
import com.acttub.actingapi.content.admin.app.AdminMetrics.AdminReadingSessionDetail;
import com.acttub.actingapi.content.admin.app.AdminMetrics.AdminReadingSessionPage;
import com.acttub.actingapi.content.admin.app.AdminService;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 리딩 회차·대본·녹음을 읽는 운영 경로. */
@RestController
@RequestMapping("/v2/admin")
@ConditionalOnExpression(AdminService.ENABLED_WHEN)
@Access(AccessLevel.OPERATOR)
class AdminReadingController {
    private static final int MAX_READING_SESSIONS = 100;

    private final AdminService admin;

    AdminReadingController(AdminService admin) {
        this.admin = admin;
    }

    @Operation(
            summary = "Reading Sessions",
            description = """
                    활성 계정의 리딩 회차를 최신순으로 읽는다. 팀 이메일과 exclude_actors 배우는
                    항상 제외하며, 자유 본문·원본 user id·이메일·오브젝트 키는 싣지 않는다.""",
            operationId = "reading_sessions_v2_admin_reading_sessions_get",
            tags = "admin")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = AdminReadingSessionPage.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @GetMapping("/reading-sessions")
    ResponseEntity<AdminReadingSessionPage> readingSessions(
            @Parameter(schema = @Schema(
                    type = "integer",
                    minimum = "1",
                    maximum = "100",
                    exclusiveMinimum = false,
                    exclusiveMaximum = false,
                    defaultValue = "50"))
            @RequestParam(name = "limit", defaultValue = "50") String rawLimit,
            @Parameter(schema = @Schema(type = "string",
                    allowableValues = {"all", "in_progress", "completed"},
                    defaultValue = "all"))
            @RequestParam(name = "status", defaultValue = "all") String rawStatus,
            @Parameter(description = "제외할 배우 가명(8자리 16진)을 쉼표로", schema = @Schema(type = "string"))
            @RequestParam(name = "exclude_actors", required = false) String rawExcludeActors,
            HttpServletResponse response) {
        noStoreEvenOnErrors(response);
        int limit = bounded(rawLimit, "limit", MAX_READING_SESSIONS);
        return privateNoStore(admin.readingSessions(
                limit,
                parseReadingStatus(rawStatus),
                parseActors(rawExcludeActors)));
    }

    private static String parseReadingStatus(String raw) {
        String status = raw.strip().toLowerCase(Locale.ROOT);
        if ("all".equals(status) || "in_progress".equals(status) || "completed".equals(status)) {
            return status;
        }
        throw queryError("literal_error", "status", "Input should be 'all', 'in_progress' or 'completed'",
                raw, Map.of("expected", "'all', 'in_progress' or 'completed'"));
    }

    @Operation(
            summary = "Reading Session Detail",
            description = """
                    회차 메타데이터와 대본 전체 줄, 그 회차에 저장된 사용자 대사 녹음을 읽는다.
                    대본·전사는 이 라이브 관리자 응답에서만 제공한다.""",
            operationId = "reading_session_v2_admin_reading_sessions__id__get",
            tags = "admin")
    @ApiResponse(
            responseCode = "200",
            description = "Successful Response",
            content = @Content(schema = @Schema(implementation = AdminReadingSessionDetail.class)))
    @GetMapping("/reading-sessions/{id}")
    ResponseEntity<AdminReadingSessionDetail> readingSession(
            @PathVariable UUID id,
            @Parameter(description = "제외할 배우 가명(8자리 16진)을 쉼표로", schema = @Schema(type = "string"))
            @RequestParam(name = "exclude_actors", required = false) String rawExcludeActors,
            HttpServletResponse response) {
        noStoreEvenOnErrors(response);
        return privateNoStore(admin.readingSession(id, parseActors(rawExcludeActors)));
    }

    @Operation(
            summary = "Reading Recording Playback",
            description = """
                    목록의 raw 녹음 id 하나를 받아 m4a 재생용 600초 URL을 만든다. 팀 이메일·
                    exclude_actors, 비활성 계정, 연결이 끊긴 보관 녹음은 존재를 구분하지 않고 404다.""",
            operationId = "reading_recording_playback_v2_admin_reading_recordings__id__playback_get",
            tags = "admin")
    @ApiResponse(
            responseCode = "200",
            description = "Successful Response",
            content = @Content(schema = @Schema(implementation = AdminReadingPlayback.class)))
    @GetMapping("/reading-recordings/{id}/playback")
    ResponseEntity<AdminReadingPlayback> readingRecordingPlayback(
            @PathVariable UUID id,
            @Parameter(description = "제외할 배우 가명(8자리 16진)을 쉼표로", schema = @Schema(type = "string"))
            @RequestParam(name = "exclude_actors", required = false) String rawExcludeActors,
            HttpServletResponse response) {
        noStoreEvenOnErrors(response);
        return privateNoStore(admin.readingRecordingPlayback(id, parseActors(rawExcludeActors)));
    }

    private static void noStoreEvenOnErrors(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
    }
}
