package com.acttub.actingapi.reading.reading.adapter.web;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.reading.reading.adapter.web.VoiceDtos.StatusResponse;
import com.acttub.actingapi.reading.reading.adapter.web.VoiceDtos.SynthesizeRequest;
import com.acttub.actingapi.reading.reading.adapter.web.VoiceDtos.SynthesizeResponse;
import com.acttub.actingapi.reading.reading.app.CloudVoiceService;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.platform.web.ApiException;
import java.util.UUID;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v2/reading/voice")
@Access(AccessLevel.PROTECTED)
class VoiceController {
    private final CloudVoiceService voices;
    private final VoiceSetCatalog voiceSets;
    private final AccessGate auth;
    VoiceController(CloudVoiceService voices, VoiceSetCatalog voiceSets, AccessGate auth) {
        this.voices = voices; this.voiceSets = voiceSets; this.auth = auth;
    }

    @Operation(summary = "Cloud voice status", tags = "v2-reading", security = @SecurityRequirement(name = "HTTPBearer"))
    @GetMapping("/status")
    StatusResponse status(@RequestParam(name = "script_id", required = false) String scriptId,
            @RequestParam(name = "session_id", required = false) String sessionId,
            @Parameter(description = "앱의 고품질 목소리 스위치를 끈 앱은 off 를 보내고 voices 로 기기 목록을 받는다")
            @RequestParam(name = "cloud_voice", required = false) String cloudVoice, HttpServletRequest request) {
        var status = voices.status(member(request).id(), uuid(scriptId), uuid(sessionId));
        return new StatusResponse(status.available(), status.freeUntil(), status.consent(), status.dailyLimit(), status.dailyUsed(),
                status.reason(), status.proOnly(), status.model(), voiceSets.set(status.engine("off".equals(cloudVoice))));
    }

    @Operation(summary = "Synthesize a reading line", tags = "v2-reading", security = @SecurityRequirement(name = "HTTPBearer"))
    @PostMapping
    SynthesizeResponse synthesize(@RequestBody(required = false) SynthesizeRequest body, HttpServletRequest request) {
        UUID userId = member(request).id();
        SynthesizeRequest ask = body == null ? new SynthesizeRequest(null, null, null, null, null) : body;
        UUID sessionId = uuid(ask.sessionId());
        UUID lineId = uuid(ask.lineId());
        var result = sessionId != null && lineId != null
                ? voices.synthesizeLine(userId, sessionId, lineId, ask.part() == null ? 0 : ask.part())
                : voices.synthesize(userId, ask.text(), ask.voice(), sessionId);
        return new SynthesizeResponse(result.audioUrl(), result.cached(), result.expiresIn());
    }

    /** 모르는 값은 없는 것과 같다 — 무료 첫 리딩으로 보지 않을 뿐 요청을 막지 않는다. */
    private static UUID uuid(String value) {
        if (value == null || value.isBlank()) return null;
        try { return UUID.fromString(value.trim()); } catch (IllegalArgumentException error) { return null; }
    }

    private AuthenticatedUser member(HttpServletRequest request) {
        AuthenticatedUser user = auth.gatedUser(request);
        if (user.guest()) throw new ApiException(403, "member_only");
        return user;
    }
}
