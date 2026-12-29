package com.acttub.actingapi.content.admin.adapter.web;

import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.parseActors;
import static com.acttub.actingapi.content.admin.adapter.web.AdminQueries.privateNoStore;

import java.util.UUID;

import com.acttub.actingapi.content.admin.app.AdminMetrics.AdminUploadPlayback;
import com.acttub.actingapi.content.admin.app.AdminService;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.node.ObjectNode;

/** ops 코어 지표와 업로드만 한 영상의 재생 주소. */
@RestController
@RequestMapping("/v2/admin")
@ConditionalOnExpression(AdminService.ENABLED_WHEN)
@Access(AccessLevel.OPERATOR)
class AdminCoreController {
    private final AdminService admin;

    AdminCoreController(AdminService admin) {
        this.admin = admin;
    }

    @Operation(
            summary = "Ops Core",
            description = """
                    ops.acttub.com 코어 지표 한 벌(지표·퍼널·일별 활동·세션 가명 목록)을 운영 DB 에서 바로 센다.
                    ops 수집기가 하루 한 번 백업에서 돌리던 SQL(resources/admin/ops-core.sql)과 같은 JSON 에
                    source=live 와 as_of(한국 시각, 분 단위)를 더한다. 팀 계정은 빼지 않고 표시만 한다.
                    exclude_actors 는 팀으로 볼 배우 가명(화면의 8자리, md5(user_id) 앞 8자리)을 쉼표로 받는다 —
                    이메일이 없는 게스트 테스트 계정을 거르는 자리다(최대 100개, 소문자 16진 8자리).""",
            operationId = "ops_core_v2_admin_ops_core_get",
            tags = "admin")
    @ApiResponse(
            responseCode = "200",
            description = "Successful Response",
            content = @Content(schema = @Schema(type = "object")))
    @GetMapping("/ops-core")
    ObjectNode opsCore(
            @Parameter(description = "팀으로 볼 배우 가명(8자리 16진)을 쉼표로", schema = @Schema(type = "string"))
            @RequestParam(name = "exclude_actors", required = false) String rawExcludeActors) {
        return admin.opsCore(parseActors(rawExcludeActors));
    }

    @Operation(
            summary = "Upload-only Video Playback",
            description = """
                    ops-core upload_only_rows 의 upload_intent_id 하나를 받아 600초 재생 URL을 만든다.
                    finalized 이고 연습 세션·연습·챌린지 참여작에 쓰이지 않았으며 파기되지 않은 영상만 재생한다.
                    팀 이메일·exclude_actors, 없음·미완료·연결됨·파기된 업로드는 존재를 구분하지 않고 404다.""",
            operationId = "upload_only_video_playback_v2_admin_upload_only_videos__id__playback_get",
            tags = "admin")
    @ApiResponse(
            responseCode = "200",
            description = "Successful Response",
            content = @Content(schema = @Schema(implementation = AdminUploadPlayback.class)))
    @GetMapping("/upload-only-videos/{id}/playback")
    ResponseEntity<AdminUploadPlayback> uploadOnlyVideoPlayback(
            @PathVariable UUID id,
            @Parameter(description = "제외할 배우 가명(8자리 16진)을 쉼표로", schema = @Schema(type = "string"))
            @RequestParam(name = "exclude_actors", required = false) String rawExcludeActors) {
        return privateNoStore(admin.uploadOnlyVideoPlayback(id, parseActors(rawExcludeActors)));
    }
}
