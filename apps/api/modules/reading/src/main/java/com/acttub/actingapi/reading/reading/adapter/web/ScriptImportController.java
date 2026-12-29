package com.acttub.actingapi.reading.reading.adapter.web;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.platform.web.ApiValidationException;
import com.acttub.actingapi.reading.reading.adapter.web.ImportDtos.ImportRequest;
import com.acttub.actingapi.reading.reading.adapter.web.ImportDtos.ImportResponse;
import com.acttub.actingapi.reading.reading.adapter.web.ImportDtos.ProgressResponse;
import com.acttub.actingapi.reading.reading.adapter.web.ImportDtos.TicketResponse;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository.ImportView;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportService;
import com.acttub.actingapi.reading.reading.domain.script.ScriptText;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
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
 * 대본 나누기 요청 — 글을 받아 나눠 저장하고 결과를 보인다 (reading.script 「나누기 작업」). 리딩 경로라 게스트도 지나지만,
 * 선택 동의 {@code script_split} 은 회원만 결정할 수 있어 게스트는 서비스에서 403 이다.
 */
@RestController
@RequestMapping("/v2/reading/imports")
@Access(AccessLevel.PROTECTED)
class ScriptImportController {
    private final ScriptImportService imports;
    private final AccessGate auth;

    ScriptImportController(ScriptImportService imports, AccessGate auth) {
        this.imports = imports;
        this.auth = auth;
    }

    @Operation(
            summary = "Import Script",
            description = """
                    대본 글(raw_text)이나 읽어 둔 원본 파일(upload_id) 하나를 받아 배역·대사로 나눠 저장하고 결과를 돌려준다.
                    나누지 못한 글도 202 이고 status 가 failed 다. 배역의 성별은 응답 뒤에 채운다.
                    upload_id 가 없거나 남의 것이면 404 script_upload_not_found, 아직 읽지 않았으면 422 script_upload_not_ready,
                    이미 대본이 된 원본은 그 글로 같은 글 판정을 해 200 duplicate_script_id 이고, allow_duplicate 로 새 대본을
                    만들려 하면 422 script_upload_used(파일을 다시 올린다).
                    새 요청은 202, 같은 request_id 의 재전송은 200 으로 같은 import_id 와 결과를 돌려준다. 같은 글이 이미 내 대본이면
                    200 duplicate_script_id 이고 나머지 칸은 null 이다.
                    예시 대본과 같은 글은 모델을 쓰지 않아 동의를 묻지 않는다(게스트도 된다). 그 밖의
                    글은 동의 없음 403 script_split_consent_required,
                    원문 100,000자나 10,000줄(빈 줄 빼고), 한 줄 20,000자 초과 422 script_too_long, 대본 수 한도 422 script_limit, 하루 20개 초과 429
                    script_split_daily_limit, 나누기 자리가 20초 안에 나지 않음 429 script_upload_busy, 같은 request_id 에 다른 본문 422 request_fingerprint_mismatch. allow_duplicate(R2.7
                    「새로 넣기」)는 같은 글의 대본이 있어도 새로 나누고, skip_script_check(R2.8 「그래도 나누기」)는 산문처럼
                    보여도 거르지 않는다. 둘 다 요청 지문에 든다.""",
            operationId = "import_script_v2_reading_imports_post",
            tags = "v2-reading",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponse(
            responseCode = "202",
            description = "나눴다 — status 가 succeeded 면 script_id, failed 면 failure 가 있다",
            content = @Content(schema = @Schema(implementation = TicketResponse.class)))
    @ApiResponse(
            responseCode = "200",
            description = "재전송(import_id 와 결과) 또는 같은 글의 대본이 이미 있음(duplicate_script_id)",
            content = @Content(schema = @Schema(implementation = TicketResponse.class)))
    @ApiResponse(
            responseCode = "422",
            description = "Validation Error",
            content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    @PostMapping
    ResponseEntity<TicketResponse> request(@Valid @RequestBody ImportRequest body, HttpServletRequest request) {
        if ((body.rawText() == null) == (body.uploadId() == null)) {
            throw ApiValidationException.valueError(List.of("body", "raw_text"),
                    "Value error, exactly one of raw_text and upload_id is required", body.rawText());
        }
        AuthenticatedUser user = auth.gatedUser(request);
        if (body.rawText() != null && ScriptText.blank(body.rawText())) {
            throw ApiValidationException.valueError(
                    List.of("body", "raw_text"), "Value error, raw_text must contain visible characters", body.rawText());
        }
        ScriptImportService.Ticket ticket = imports.request(user.id(), user.guest(), body.requestId(),
                new ScriptImportService.Submission(body.title(), body.rawText(), body.source().name(),
                        Boolean.TRUE.equals(body.allowDuplicate()), Boolean.TRUE.equals(body.skipScriptCheck()), body.uploadId()));
        return ResponseEntity.status(ticket.accepted() ? 202 : 200)
                .body(ticket.result() == null ? TicketResponse.duplicate(ticket.duplicateScriptId()) : TicketResponse.of(ticket.result()));
    }

    @Operation(
            summary = "Get Import",
            description = "나누기 요청의 결과. 접수 응답과 같은 값이라 접수 응답만 읽는 앱은 묻지 않아도 된다. 없는 것과 남의 것은 같은 404 import_not_found 다.",
            operationId = "get_import_v2_reading_imports__import_id__get",
            tags = "v2-reading",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponse(
            responseCode = "200",
            description = "Successful Response",
            content = @Content(schema = @Schema(implementation = ImportResponse.class)))
    @GetMapping("/{import_id}")
    ImportResponse get(@PathVariable("import_id") UUID importId, HttpServletRequest request) {
        ImportView view = imports.find(auth.gatedUser(request).id(), importId);
        return new ImportResponse(view.id(), view.status(), new ProgressResponse(view.doneLines(), view.totalLines(), view.percent()),
                view.scriptId(), view.failure() == null ? null : view.failure().dbValue());
    }
}
