package com.acttub.actingapi.reading.reading.adapter.web;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.web.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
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
@RestController
@Access(AccessLevel.OUTSIDE_GATE)
class VoiceSampleController {
    private static final String CACHE = "public, max-age=86400";

    private final VoiceSetCatalog voiceSets;

    VoiceSampleController(VoiceSetCatalog voiceSets) {
        this.voiceSets = voiceSets;
    }

    @Operation(
            summary = "Get Voice Sample",
            description = """
                    상대역 목소리 미리 듣기 샘플(한국어 한 문장). 로그인·앱 판 헤더 없이 받는다. file 은 상태 응답 voices 의
                    sample_url 끝의 파일 이름이고, 목록에 없는 이름은 404 voice_sample_not_found 다. 하루 캐시한다.""",
            operationId = "get_voice_sample_v2_public_reading_voice_samples__file__get",
            tags = "v2-reading")
    @ApiResponse(responseCode = "200", description = "Successful Response", content = {
            @Content(mediaType = "audio/mp4", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "audio/mpeg", schema = @Schema(type = "string", format = "binary"))})
    @GetMapping(VoiceSetCatalog.SAMPLE_PATH + "{file}")
    ResponseEntity<Resource> sample(@PathVariable("file") String file) {
        VoiceSetCatalog.Sample sample = voiceSets.sample(file);
        if (sample == null) throw new ApiException(404, "voice_sample_not_found");
        return ResponseEntity.ok().contentType(sample.type()).header(HttpHeaders.CACHE_CONTROL, CACHE)
                .body(sample.body());
    }
}
