package com.acttub.actingapi.reading.reading.app;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 고품질 목소리로 읽을 줄의 말투와 태그(reading.cloud-voice 「상대역 말투」, SOMA-1231). 앱이 줄 id 를 보낼 때만 쓴다 — 보내지 않는
 * 옛 앱의 요청은 태그 없이 예전과 똑같다.
 */
public interface VoiceDirections {

    /**
     * @param tone 그 대본의 말투({@code neutral}·{@code scene})
     * @param tag Gemini 에 대사 앞에 붙일 태그(괄호 안). 담담하게면 늘 같은 태그, 장면에 맞게면 줄마다 만든 태그이고 만들지 못했으면
     *        담담하게의 태그다
     */
    record Direction(String tone, String tag) {
    }

    /**
     * 이 줄에 붙일 말투·태그. 장면에 맞게인데 저장한 태그가 없으면 텍스트 모델로 만든다(그 대본의 다음 몇 줄까지 함께).
     *
     * @return 내 대본의 줄이 아니거나 모르는 줄이면 {@code null} — 태그 없이 만든다
     */
    Direction direct(UUID userId, UUID lineId);

    /**
     * {@link #direct} 와 같되 새로 만들지 않는다. 장면에 맞게인데 저장한 태그가 없으면 {@code null}. 무료 재연습처럼 이미 만든 음성만
     * 찾을 때 쓴다.
     */
    Direction known(UUID userId, UUID lineId);

    /** {@link #known} 을 여러 줄에. 모르는 줄은 빠진다. */
    default Map<UUID, Direction> knownAll(UUID userId, Collection<UUID> lineIds) {
        Map<UUID, Direction> known = new HashMap<>();
        for (UUID lineId : lineIds) {
            Direction direction = known(userId, lineId);
            if (direction != null) known.put(lineId, direction);
        }
        return known;
    }

    VoiceDirections NONE = new VoiceDirections() {
        @Override
        public Direction direct(UUID userId, UUID lineId) {
            return null;
        }

        @Override
        public Direction known(UUID userId, UUID lineId) {
            return null;
        }
    };
}
