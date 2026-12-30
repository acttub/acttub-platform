package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.ScriptImportFailure;
import com.acttub.actingapi.reading.reading.ScriptDtos.ReadingScriptSourceInput;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

final class ImportDtos {
    private ImportDtos() {
    }

    /**
     * 대본 하나를 나눠 달라는 요청. 글({@code raw_text})이나 읽어 둔 원본 파일({@code upload_id}) 가운데 하나만 싣는다. 제목이
     * 없으면 서버가 글에서 고른다.
     *
     * @param allowDuplicate R2.7 「새로 넣기」 — 같은 글의 대본이 있어도 새로 나눈다(하루 한도에 센다)
     * @param skipScriptCheck R2.8 「그래도 나누기」 — 산문처럼 보여도 거르지 않고 나눈다
     */
    record ReadingImportRequest(
            @NotNull UUID requestId,
            @Schema(nullable = true, maxLength = ScriptRules.TITLE_MAX) @Size(max = ScriptRules.TITLE_MAX) String title,
            @Schema(nullable = true, description = "upload_id 가 없을 때 필수") String rawText,
            @Schema(nullable = true, description = "POST /v2/reading/uploads/{upload_id}/complete 를 마친 원본. raw_text 가 없을 때 필수")
            UUID uploadId,
            @NotNull ReadingScriptSourceInput source,
            @Schema(defaultValue = "false") Boolean allowDuplicate,
            @Schema(defaultValue = "false") Boolean skipScriptCheck) {
    }

    /** 원본 파일을 올릴 자리를 달라는 요청. 확장자로 형식을 거르고 크기는 서명에 묶는다. */
    record ReadingUploadRequest(
            @NotNull @NotBlank @Size(max = 255) String fileName,
            @NotNull @Positive Long byteSize) {
    }

    /** 올릴 자리. 기기는 {@code upload_url} 에 {@code Content-Type: content_type} 으로 파일을 PUT 한다. */
    record ReadingUpload(UUID uploadId, String uploadUrl, String contentType, Instant expiresAt) {
    }

    /**
     * 나눈 결과. 새 요청·재전송이면 {@code import_id} 와 결과가 있다 — {@code status}·{@code script_id}·{@code failure} 는
     * {@link ImportResponse} 와 같은 값이다. 같은 글의 대본이 이미 있으면 {@code duplicate_script_id} 만 있다(R2.7).
     */
    record ReadingImportTicket(@Schema(nullable = true) UUID importId, @Schema(nullable = true) UUID duplicateScriptId,
            @Schema(nullable = true, allowableValues = {"pending", "running", "succeeded", "failed"}) String status,
            @Schema(nullable = true) UUID scriptId,
            @Schema(nullable = true, implementation = ScriptImportFailure.class) String failure) {

        static ReadingImportTicket of(ScriptImports.ImportView result) {
            return new ReadingImportTicket(result.id(), null, result.status(), result.scriptId(),
                    result.failure() == null ? null : result.failure().dbValue());
        }

        static ReadingImportTicket duplicate(UUID scriptId) {
            return new ReadingImportTicket(null, scriptId, null, null, null);
        }
    }

    /**
     * 요청의 상태. {@code succeeded} 면 {@code script_id} 로 대본을 연다. {@code failed} 면 {@code failure} 가 이유다.
     *
     * @param progress 나눈 줄 수 — 화면의 「N / M줄」
     */
    record ReadingImport(UUID id,
            @Schema(allowableValues = {"pending", "running", "succeeded", "failed"}) String status,
            ReadingImportProgress progress, @Schema(nullable = true) UUID scriptId,
            @Schema(nullable = true, implementation = ScriptImportFailure.class) String failure) {
    }

    record ReadingImportProgress(int doneLines, int totalLines,
            @Schema(description = "화면 진행률(0~100%). 접수하면서 다 나누므로 성공한 요청은 100, 나머지는 0 이다.") int percent) {
    }
}
