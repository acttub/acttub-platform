package com.acttub.actingapi.reading.reading.adapter.web;

import java.time.OffsetDateTime;
import com.fasterxml.jackson.annotation.JsonProperty;

final class VoiceDtos {
    private VoiceDtos() {}
    /** @param lineId 대본의 줄(SOMA-1231) — 있으면 그 대본의 상대역 말투로 만든다. 옛 앱은 보내지 않는다 */
    record SynthesizeRequest(String text, String voice, @JsonProperty("session_id") String sessionId,
            @JsonProperty("line_id") String lineId) {}
    record StatusResponse(boolean available, @JsonProperty("free_until") OffsetDateTime freeUntil,
            String consent, @JsonProperty("daily_limit") int dailyLimit, @JsonProperty("daily_used") int dailyUsed,
            String reason, @JsonProperty("pro_only") boolean proOnly) {}
    record SynthesizeResponse(@JsonProperty("audio_url") String audioUrl, boolean cached,
            @JsonProperty("expires_in") int expiresIn) {}
}
