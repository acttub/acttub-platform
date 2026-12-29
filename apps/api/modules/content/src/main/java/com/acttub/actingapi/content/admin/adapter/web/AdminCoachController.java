package com.acttub.actingapi.content.admin.adapter.web;

import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.bounded;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.parseActors;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.privateNoStore;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.queryError;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.content.admin.app.AdminMetrics.AdminActorNames;
import com.acttub.actingapi.content.admin.app.AdminMetrics.AdminAdvisorActors;
import com.acttub.actingapi.content.admin.app.AdminMetrics.AdminAdvisorSessions;
import com.acttub.actingapi.content.admin.app.AdminMetrics.AdminSessions;
import com.acttub.actingapi.content.admin.app.AdminService;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 코치 대화와 그 주인의 이름표를 읽는 운영 경로. */
@RestController
@RequestMapping("/v2/admin")
@ConditionalOnExpression(AdminService.ENABLED_WHEN)
@Access(AccessLevel.OPERATOR)
class AdminCoachController {
    private static final int MAX_SESSIONS = 50;
    /** 자문단 한 기수(사람당 9회 안팎)를 한 번에 다 보는 크기다. */
    private static final int MAX_ADVISOR_SESSIONS = 200;

    private final AdminService admin;

    AdminCoachController(AdminService admin) {
        this.admin = admin;
    }

    @Operation(summary = "Sessions", operationId = "sessions_v2_admin_sessions_get", tags = "admin")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = AdminSessions.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @GetMapping("/sessions")
    AdminSessions sessions(
            @Parameter(schema = @Schema(
                    type = "integer",
                    minimum = "1",
                    maximum = "50",
                    exclusiveMinimum = false,
                    exclusiveMaximum = false,
                    defaultValue = "20"))
            @RequestParam(name = "limit", defaultValue = "20") String rawLimit,
            @Parameter(description = "쉼표로 나눈 coach_session_id(최대 50개). 주면 그 세션들만 최신순으로 준다.")
            @RequestParam(name = "ids", required = false) String rawIds,
            @Parameter(description = "제외할 배우 가명(8자리 16진)을 쉼표로", schema = @Schema(type = "string"))
            @RequestParam(name = "exclude_actors", required = false) String rawExcludeActors) {
        int limit = bounded(rawLimit, "limit", MAX_SESSIONS);
        return admin.sessions(limit, sessionIds(rawIds), parseActors(rawExcludeActors));
    }

    /** 쉼표로 나눈 UUID 목록. 빈 값은 '조건 없음'이고, 못 읽거나 {@link #MAX_SESSIONS} 개를 넘으면 422 다. */
    private static List<UUID> sessionIds(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        LinkedHashSet<UUID> ids = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String value = part.strip();
            if (value.isEmpty()) {
                continue;
            }
            try {
                ids.add(UUID.fromString(value));
            } catch (IllegalArgumentException exception) {
                throw queryError("uuid_parsing", "ids", "Input should be a valid UUID", value, null);
            }
        }
        if (ids.size() > MAX_SESSIONS) {
            throw queryError("too_long", "ids", "List should have at most " + MAX_SESSIONS + " items",
                    Integer.toString(ids.size()), Map.of("max_length", MAX_SESSIONS));
        }
        return List.copyOf(ids);
    }

    @Operation(
            summary = "Advisor Sessions",
            description = """
                    자문위원 계정(서버에 둔 자문위원 목록의 이메일 해시)의 코치 대화만
                    최신순으로 읽는다. 가명·코치 성격·대화 원문과 1시간 영상 재생 주소를 내고, 이메일·user id 는 응답하지 않는다.""",
            operationId = "advisor_sessions_v2_admin_advisor_sessions_get",
            tags = "admin")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = AdminAdvisorSessions.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @GetMapping("/advisor-sessions")
    ResponseEntity<AdminAdvisorSessions> advisorSessions(
            @Parameter(schema = @Schema(
                    type = "integer",
                    minimum = "1",
                    maximum = "200",
                    exclusiveMinimum = false,
                    exclusiveMaximum = false,
                    defaultValue = "100"))
            @RequestParam(name = "limit", defaultValue = "100") String rawLimit) {
        int limit = bounded(rawLimit, "limit", MAX_ADVISOR_SESSIONS);
        return privateNoStore(admin.advisorSessions(limit));
    }

    @Operation(
            summary = "Actor Names",
            description = """
                    ops 화면에서 사람을 이름으로 찾기 위한 가명(md5(user_id) 앞 8자리) → 프로필 이름 표다.
                    이름이 있는 활성 계정만 가명순으로 낸다. 이메일·user id 는 응답하지 않는다. ops 는 이 값을
                    저장소·스냅샷에 남기지 않고 볼 때만 받아 쓴다.""",
            operationId = "actor_names_v2_admin_actor_names_get",
            tags = "admin")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = AdminActorNames.class)))
    })
    @GetMapping("/actor-names")
    ResponseEntity<AdminActorNames> actorNames() {
        return privateNoStore(admin.actorNames());
    }

    @Operation(
            summary = "Advisor Actors",
            description = """
                    세션 화면에 자문위원 이름표를 붙이기 위한 가명(md5(user_id) 앞 8자리) → 자문위원 해시 표다. 가명순이고
                    advisor_hash 는 advisor-sessions 의 것과 같다. 대화·이메일·user id 는 싣지 않는다.""",
            operationId = "advisor_actors_v2_admin_advisor_actors_get",
            tags = "admin")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = AdminAdvisorActors.class)))
    })
    @GetMapping("/advisor-actors")
    ResponseEntity<AdminAdvisorActors> advisorActors() {
        return privateNoStore(admin.advisorActors());
    }
}
