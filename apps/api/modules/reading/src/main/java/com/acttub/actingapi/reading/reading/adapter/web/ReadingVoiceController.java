package com.acttub.actingapi.reading.reading.adapter.web;

import java.util.UUID;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.reading.reading.adapter.ReadingVoiceConfiguration;
import com.acttub.actingapi.reading.reading.adapter.voice.ReadingVoiceCoaching;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.web.ApiException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 리딩 완료 화면의 「방금 읽은 대본으로 코칭도 받아볼까요?」 카드(SOMA-791). 소리 든 내 대사 녹음이 3줄 이상이면 {@code available}
 * 이고, 그 리딩 회차로 이미 시작한 코칭이 있으면 {@code practice_id} 를 준다. 남의·없는 회차는 404 session_not_found 다.
 */
@RestController
@RequestMapping("/v2/reading")
@ConditionalOnExpression(ReadingVoiceConfiguration.ENABLED)
@Access(AccessLevel.PROTECTED)
class ReadingVoiceController {

    private final ReadingVoiceCoaching coaching;
    private final AccessGate auth;

    ReadingVoiceController(ReadingVoiceCoaching coaching, AccessGate auth) {
        this.coaching = coaching;
        this.auth = auth;
    }

    @Schema(name = "ReadingVoiceCoaching", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record AvailabilityResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean available,
            @JsonProperty("practice_id") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                    description = "이 리딩 회차로 이미 시작한 코칭") UUID practiceId) {
    }

    @Operation(summary = "Get Reading Voice Coaching", operationId = "reading_voice_coaching_v2_reading_sessions__session_id__voice_coaching_get", tags = "v2-reading",
            security = @SecurityRequirement(name = "HTTPBearer"),
            description = "리딩 녹음으로 바로 코칭을 시작할 수 있는가. 남의·없는 회차는 404 session_not_found.")
    @GetMapping("/sessions/{session_id}/voice-coaching")
    AvailabilityResponse get(@PathVariable("session_id") UUID sessionId, HttpServletRequest request) {
        UUID userId = auth.gatedUser(request).id();
        ReadingVoiceCoaching.Availability availability = coaching.availability(userId, sessionId);
        if (availability == null) throw new ApiException(404, "session_not_found");
        return new AvailabilityResponse(availability.available(), availability.practiceId());
    }
}
