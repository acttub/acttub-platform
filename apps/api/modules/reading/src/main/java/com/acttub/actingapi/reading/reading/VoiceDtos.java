package com.acttub.actingapi.reading.reading;

import java.time.OffsetDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

final class VoiceDtos {
    private VoiceDtos() {}
    record SynthesizeRequest(
            @Schema(description = "읽을 글. line_id 로 요청하면 쓰지 않는다") String text,
            @Schema(description = "목소리 자리(M1~M5·F1~F5). line_id 로 요청하면 쓰지 않는다") String voice,
            String sessionId,
            @Schema(description = "읽을 줄. session_id 와 함께 보내면 서버가 그 줄의 글과 목소리로 만든다")
            String lineId,
            @Schema(description = "여러 말로 나눠 읽는 줄(speech 의 ⟦en⟧ 표시)의 조각 번호, 0부터. 없으면 0") Integer part) {}
    record StatusResponse(boolean available, OffsetDateTime freeUntil,
            String consent, int dailyLimit, int dailyUsed,
            String reason, boolean proOnly,
            @Schema(description = "서버가 지금 고품질 목소리를 만드는 모델의 이름. 앱은 받아 둔 음성을 이 이름과 함께 기억해, 이름이 바뀌면 옛 음성을 쓰지 않는다")
            String voiceModel,
            @Schema(description = "이 사람이 상대 대사를 들을 엔진의 목소리 목록(reading.cast 「목소리 목록」)") VoiceSet voices) {}
    record SynthesizeResponse(String audioUrl, boolean cached,
            int expiresIn) {}

    /** 한 엔진의 목소리 자리 목록. 목록 순서가 R3 메뉴 순서다(자동 배정은 자리 번호 순서). */
    record VoiceSet(
            @Schema(allowableValues = {"cloud", "device"},
                    description = "상대 대사를 들을 엔진. 고품질 목소리를 쓸 수 있고 동의했고 남은 한도가 있으면 cloud, 아니면(앱 스위치를 끈 cloud_voice=off 포함) device")
            String engine,
            @Schema(description = "여자 자리 F1~F5 다섯") List<VoiceSlot> female,
            @Schema(description = "남자 자리 M1~M5 다섯") List<VoiceSlot> male) {
    }

    record VoiceSlot(
            @Schema(allowableValues = {"F1", "F2", "F3", "F4", "F5", "M1", "M2", "M3", "M4", "M5"},
                    description = "목소리 자리. 배역의 voice_preset·voice 와 같은 값이다")
            String preset,
            VoiceName name,
            @Schema(description = "미리 듣기 샘플의 경로(/v2/public/reading/voice-samples/…). 로그인·앱 판 헤더 없이 받는다")
            String sampleUrl,
            @Schema(allowableValues = {"F1", "F2", "F3", "F4", "F5", "M1", "M2", "M3", "M4", "M5"},
                    description = "기기 목소리 모델(Supertonic)로 이 자리를 읽을 때의 스타일")
            String deviceStyle) {
    }

    /** 화면에 보일 목소리 이름. 앱 언어로 고른다. */
    record VoiceName(String ko, String en) {
    }
}
