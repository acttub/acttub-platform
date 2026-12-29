package com.acttub.actingapi.reading.reading.app;

import java.nio.file.Path;

import com.acttub.actingapi.reading.reading.domain.PronunciationRules.ScoredLine;

/**
 * 줄 녹음 하나를 채점 서비스(apps/pron)에 보낸다. 실패하면 던진다 — 다시 보내도 같은 거절은 {@link Rejected}(너무 긴 녹음은
 * {@link TooLong}), 그 밖의 예외는 서비스가 잠깐 답하지 못한 것일 수 있다.
 */
public interface PronunciationScorer {

    Scored score(Path audio, String contentType, String scriptText);

    /** 지금 떠 있는 채점 서비스의 모델 이름. 답하지 못하면 던진다 — 서비스가 살아 있는지도 이것으로 본다. */
    String modelVersion();

    /** 채점 서비스가 이 녹음이나 글을 받지 않는다(400·413·422). 다시 보내도 같다. */
    class Rejected extends IllegalStateException {
        public Rejected(String message) {
            super(message);
        }
    }

    /** 채점 서비스가 소리 없는 앞뒤를 잘라 내고도 녹음이 너무 길다고 거절했다(422 {@code audio_too_long}). */
    final class TooLong extends Rejected {
        public TooLong(String message) {
            super(message);
        }
    }

    /** @param serverTime 채점 서비스가 이 줄에 쓴 시간. 옛 채점 서비스는 주지 않는다({@code null}) */
    record Scored(ScoredLine line, String modelVersion, ServerTime serverTime) {
        public Scored(ScoredLine line, String modelVersion) {
            this(line, modelVersion, null);
        }
    }

    /**
     * 채점 서비스가 줄 하나에 쓴 시간(ms). {@code totalMs} 는 요청을 받고 답을 만들기까지 전부이고 나머지 셋이 그 안에 든다.
     *
     * @param decodeMs 녹음을 파형으로 풀고 소리 없는 앞뒤를 잘라 내기
     * @param modelMs 음소 인식 모델 계산
     * @param gopMs 음소 비교·시각 정렬·대본 닮음
     */
    record ServerTime(long decodeMs, long modelMs, long gopMs, long totalMs) {
    }
}
