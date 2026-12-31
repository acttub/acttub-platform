package com.acttub.actingapi.reading.reading;

import java.util.UUID;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.reading.reading.ScriptCocreateDtos.PendingSampleScript;
import com.acttub.actingapi.reading.reading.ScriptCocreateDtos.SampleScriptCreateRequest;
import com.acttub.actingapi.reading.reading.ScriptCocreateDtos.SampleScriptLimits;
import com.acttub.actingapi.reading.reading.ScriptCocreateDtos.SampleScriptRestoreRequest;
import com.acttub.actingapi.reading.reading.ScriptCocreateDtos.SampleScriptRevisionRequest;
import com.acttub.actingapi.reading.reading.ScriptCocreateDtos.SampleScript;
import com.acttub.actingapi.reading.reading.ScriptCocreateDtos.SampleScriptSaved;
import com.acttub.actingapi.reading.reading.CocreateRules.Experience;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.acttub.actingapi.platform.web.ValidationErrors;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 찍을 대사 같이 만들기 (SOMA-721). 감정·상황·원하는 방향으로 AI 가 생성 대본을 만들고, 고치고(성공한 수정만 무료 3회),
 * 확정하면 「내 대본」(reading.script)에 저장한다. 회원 전용이다 — 경로가 {@code /v2/reading/**} 밖이다.
 */
@Tag(name = "v2-sample-scripts")
@RestController
@RequestMapping("/v2/sample-scripts")
@Access(AccessLevel.PROTECTED)
class ScriptCocreateController {
    private final ScriptCocreateService cocreations;
    private final AccessGate auth;

    ScriptCocreateController(ScriptCocreateService cocreations, AccessGate auth) {
        this.cocreations = cocreations;
        this.auth = auth;
    }

    @Operation(description = """
                    감정·상황·원하는 방향과 배역 수(1~4, 1은 독백)·분량(1·3·10분, 추정)으로 생성 대본을 만든다. 새로 만들면 201,
                    같은 request_id 로 다시 오면 먼저 만든 것을 200 으로 준다. 같은 request_id 가 아직 만드는 중이면 409
                    sample_script_in_progress. 하루(한국 시간 자정부터) 한도를 넘으면 무료 한도가 걸리는 회원은 3개 초과 429
                    free_sample_script_daily_limit, 그 밖(Pro 등)은 20개 초과 429 sample_script_daily_limit.
                    배역 수·분량이 범위 밖이면 422 sample_script_invalid_options, 모델이 실패하거나 검사를 통과하지 못하면
                    502 sample_script_failed.""")
    @ApiResponse(responseCode = "201", description = "만들었다")
    @ApiResponse(responseCode = "200", description = "같은 request_id 의 재전송")
    @PostMapping
    ResponseEntity<SampleScript> createSampleScript(
            @Valid @RequestBody SampleScriptCreateRequest body,
            HttpServletRequest request) {
        UUID userId = auth.gatedUser(request).id();
        ScriptCocreateService.View view = cocreations.generate(userId, body.requestId(), new ScriptCocreateService.Request(
                experience(body.experience()), body.age(), body.gender() == null ? null : body.gender().name(),
                body.goal() == null ? null : body.goal().name(), body.emotion(), body.situation(), body.direction(),
                body.characterCount() == null ? 1 : body.characterCount(),
                body.lengthMinutes() == null ? 1 : body.lengthMinutes()));
        return ResponseEntity.status(view.created() ? 201 : 200).body(SampleScript.of(view));
    }

    @Operation(description = "한국 시간으로 오늘 더 만들 수 있는 대본 수와 무료 한도 적용 여부를 준다. 조회로 횟수가 줄지 않는다.")
    @GetMapping("/limits")
    SampleScriptLimits getSampleScriptLimits(HttpServletRequest request) {
        var today = cocreations.today(auth.gatedUser(request).id());
        return new SampleScriptLimits(today.left(), today.free());
    }

    @Operation(description = """
                    최근 24시간 안에 만들기 시작한 내 미확정 대본 가운데 가장 최근 한 건을 준다. 실패했거나 5분 이상
                    만드는 중인 건은 건너뛴다. 만드는 중이면 making과 null, 완성되면 ready와 지금 버전을 준다.""")
    @ApiResponse(responseCode = "200", description = "만들고 있거나 완성한 대본")
    @ApiResponse(responseCode = "204", description = "이어갈 대본이 없다", content = @Content)
    @GetMapping("/pending")
    ResponseEntity<PendingSampleScript> getPendingSampleScript(HttpServletRequest request) {
        var pending = cocreations.pending(auth.gatedUser(request).id());
        return pending == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(PendingSampleScript.of(pending));
    }

    @Operation(description = "생성 대본의 지금 버전. 없는 것과 남의 것은 같은 404 sample_script_not_found 다.")
    @GetMapping("/{sample_script_id}")
    SampleScript getSampleScript(@PathVariable("sample_script_id") UUID id, HttpServletRequest request) {
        return SampleScript.of(cocreations.find(auth.gatedUser(request).id(), id));
    }

    @Operation(description = """
                    지금 버전(base_version)을 자유 요청·배역 수·분량으로 한 번에 고친다. 성공한 수정만 세고 무료 3회다(버전을 되돌려도
                    돌려주지 않는다). 다 쓰면 429 sample_script_revision_limit, 지금 버전이 아니면 409 sample_script_version_conflict,
                    다른 수정 중이면 409 sample_script_busy, 확정한 대본이면 409 sample_script_saved, 바꿀 것이 없으면 422
                    sample_script_no_change, 고치지 못하면 502 sample_script_revision_failed(원본·횟수 그대로).""")
    @ValidationErrors(false)
    @PostMapping("/{sample_script_id}/revisions")
    SampleScript reviseSampleScript(
            @PathVariable("sample_script_id") UUID id, @Valid @RequestBody SampleScriptRevisionRequest body, HttpServletRequest request) {
        return SampleScript.of(cocreations.revise(auth.gatedUser(request).id(), id,
                new ScriptCocreateService.Revision(body.baseVersion(), body.text(), body.characterCount(), body.lengthMinutes())));
    }

    @Operation(summary = "Restore Sample Script Version",
            description = "지난 버전을 지금 버전으로 되돌린다. 사용한 수정 횟수는 그대로다. 없는 버전 422 sample_script_version_not_found.")
    @ValidationErrors(false)
    @PostMapping("/{sample_script_id}/restore")
    SampleScript restoreSampleScript(
            @PathVariable("sample_script_id") UUID id, @Valid @RequestBody SampleScriptRestoreRequest body, HttpServletRequest request) {
        return SampleScript.of(cocreations.restore(auth.gatedUser(request).id(), id, body.version()));
    }

    @Operation(description = """
                    확정 — 지금 버전을 「내 대본」(reading.script)에 저장하고 script_id 를 준다. 처음이면 201, 이미 저장했으면 200 으로
                    같은 script_id 다. 대본 수 한도는 리딩과 같다(422 script_limit).""")
    @ApiResponse(responseCode = "201", description = "저장했다")
    @ApiResponse(responseCode = "200", description = "이미 저장했다")
    @PostMapping("/{sample_script_id}/save")
    ResponseEntity<SampleScriptSaved> saveSampleScript(
            @PathVariable("sample_script_id") UUID id,
            HttpServletRequest request) {
        AuthenticatedUser user = auth.gatedUser(request);
        ScriptCocreateService.Saved saved = cocreations.save(user.id(), user.guest(), id);
        return ResponseEntity.status(saved.created() ? 201 : 200).body(new SampleScriptSaved(saved.id(), saved.scriptId()));
    }

    private static Experience experience(ScriptCocreateDtos.SampleScriptExperience input) {
        if (input == null) {
            return Experience.BEGINNER;
        }
        return switch (input) {
            case beginner -> Experience.BEGINNER;
            case exam -> Experience.EXAM;
            case experienced -> Experience.EXPERIENCED;
        };
    }
}
