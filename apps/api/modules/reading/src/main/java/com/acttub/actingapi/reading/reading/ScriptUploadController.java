package com.acttub.actingapi.reading.reading;

import java.util.UUID;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.reading.reading.ImportDtos.ReadingUploadRequest;
import com.acttub.actingapi.reading.reading.ImportDtos.ReadingUpload;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 대본 원본 파일 — 올릴 자리를 내주고, 올라온 파일에서 글자를 뽑아 둔다 (reading.script 「원본 파일」). 나누기 요청은
 * {@code upload_id} 로 그 글을 쓴다({@link ScriptImportController}).
 */
@Tag(name = "v2-reading")
@RestController
@RequestMapping("/v2/reading/uploads")
@Access(AccessLevel.PROTECTED)
class ScriptUploadController {
    private final ScriptUploadService uploads;
    private final AccessGate auth;

    ScriptUploadController(ScriptUploadService uploads, AccessGate auth) {
        this.uploads = uploads;
        this.auth = auth;
    }

    @Operation(description = """
                    대본 원본 파일을 올릴 자리를 내준다. 기기는 upload_url 에 Content-Type: content_type 으로 파일을 PUT 하고
                    (주소는 15분, 크기는 byte_size 로 서명에 묶인다) complete 를 부른다. 50,000,000바이트 초과 422
                    script_file_too_large, 확장자가 txt·docx·pdf·hwp·hwpx 밖이면 422 script_file_unreadable, 동의 없음 403
                    script_split_consent_required, 24시간 동안 50개를 넘겨 받으면 429 script_split_daily_limit, 스토리지 없음
                    503 storage_not_configured.""")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ReadingUpload createScriptUpload(@Valid @RequestBody ReadingUploadRequest body, HttpServletRequest request) {
        ScriptUploadService.NewUpload created = uploads.reserve(auth.gatedUser(request).id(), body.fileName(), body.byteSize());
        return new ReadingUpload(created.uploadId(), created.uploadUrl(), created.contentType(), created.expiresAt());
    }

    @Operation(description = """
                    올라온 파일을 받아 글자를 뽑아 둔다. 끝나면 204 이고 다시 불러도(대본에 연결된 뒤에도) 204 다. 그 뒤
                    POST /v2/reading/imports 에 upload_id 를 싣는다. 아직 안 올라왔으면 422 script_upload_not_ready, 글자를 못
                    뽑으면(형식 밖·한글 97·스캔한 PDF·암호·깨진 파일·빈 문서·받기와 뽑기 45초 초과) 422 script_file_unreadable,
                    뽑은 글이 100,000자나 10,000줄(빈 줄 빼고)을 넘으면 422 script_too_long 이고, 이 둘은 다시 불러도 읽지 않고 같은
                    답을 한다(고친 파일은 새 자리로 올린다). 읽기 자리(서버에 하나, 한 사람은 한 번에 하나)가 10초 안에 나지 않으면 429
                    script_upload_busy, 없는 것과 남의 것은 404 script_upload_not_found.""")
    @PostMapping("/{upload_id}/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void completeScriptUpload(@PathVariable("upload_id") UUID uploadId, HttpServletRequest request) {
        uploads.read(auth.gatedUser(request).id(), uploadId);
    }
}
