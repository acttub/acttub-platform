package com.acttub.actingapi.reading.reading;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.util.UUID;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.security.AccessGate;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "v2-reading")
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

    @Schema(name = "ReadingVoiceCoaching")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record AvailabilityResponse(boolean available,
            @Schema(nullable = true, description = "이 리딩 회차로 이미 시작한 코칭") UUID practiceId) {
    }

    @Operation(summary = "Get Reading Voice Coaching",
            description = "리딩 녹음으로 바로 코칭을 시작할 수 있는가. 남의·없는 회차는 404 session_not_found.")
    @ApiResponse(responseCode = "200", description = "OK")
    @GetMapping("/sessions/{session_id}/voice-coaching")
    AvailabilityResponse readingVoiceCoaching(@PathVariable("session_id") UUID sessionId, HttpServletRequest request) {
        UUID userId = auth.gatedUser(request).id();
        ReadingVoiceCoaching.Availability availability = coaching.availability(userId, sessionId);
        refuseIf(availability == null, 404, "session_not_found");
        return new AvailabilityResponse(availability.available(), availability.practiceId());
    }
}
