package com.acttub.actingapi.reading.reading.app;

import java.nio.file.Path;
import java.time.Duration;

/** 다시 받아쓸 녹음의 소리를 뽑아 재고 받아쓴다. 구현은 ffmpeg·받아쓰기 모델을 쓴다. */
public interface RetranscribeAudio {

    /** 모델에 보낼 소리를 앞에서부터 {@code longest} 까지만 뽑아 잰다. */
    Sound extract(Path recording, Duration longest);

    /** 받아쓴 글. 들린 말이 없으면 빈 문자열. 바깥 서비스 실패는 던진다. */
    String transcribe(Path wav);

    /**
     * @param wav 뽑은 소리. 부르는 쪽이 지운다
     * @param length 뽑은 소리의 길이
     * @param peakDb 가장 큰 소리(dBFS). 완전한 무음이면 {@link Double#NEGATIVE_INFINITY}
     */
    record Sound(Path wav, Duration length, double peakDb) {
    }
}
