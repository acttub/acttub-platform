package com.acttub.actingapi.reading.reading;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 상대역 목소리 미리 듣기 샘플 (reading.cast 「목소리 목록」, SOMA-1265). 몸통을 {@link Resource} 로 주어 Range 요청(iOS
 * 재생기)도 받는다.
 */
@Tag(name = "v2-reading")
@RestController
@Access(AccessLevel.OUTSIDE_GATE)
class VoiceSampleController {
    private final VoiceSetCatalog voiceSets;

    VoiceSampleController(VoiceSetCatalog voiceSets) {
        this.voiceSets = voiceSets;
    }

    private static final String CACHE = "public, max-age=86400";

    @Operation(description = """
                    상대역 목소리 미리 듣기 샘플(한국어 한 문장). 로그인·앱 판 헤더 없이 받는다. file 은 상태 응답 voices 의
                    sample_url 끝의 파일 이름이고, 목록에 없는 이름은 404 voice_sample_not_found 다. 하루 캐시한다.""")
    @SecurityRequirements
    @ApiResponse(responseCode = "200",
            description = "Successful Response",
            content = {
            @Content(mediaType = "audio/mp4", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "audio/mpeg", schema = @Schema(type = "string", format = "binary"))})
    @GetMapping(VoiceSetCatalog.SAMPLE_PATH + "{file}")
    ResponseEntity<Resource> getVoiceSample(@PathVariable("file") String file) {
        VoiceSetCatalog.Sample sample = voiceSets.sample(file);
        refuseIf(sample == null, 404, "voice_sample_not_found");
        return ResponseEntity.ok().contentType(sample.type()).header(HttpHeaders.CACHE_CONTROL, CACHE)
                .body(sample.body());
    }
}
