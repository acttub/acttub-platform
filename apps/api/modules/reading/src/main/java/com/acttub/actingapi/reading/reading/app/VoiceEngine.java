package com.acttub.actingapi.reading.reading.app;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;

/**
 * 고품질 목소리를 만드는 엔진(cloud-voice.md 「엔진과 단계」). 서버마다 하나다 — S3 Pro 키가 있으면 {@link S3ProVoiceEngine},
 * 없으면 {@link GeminiVoiceEngine}. 캐시·사용량·붙들기는 {@link CloudVoiceService} 가 갖고, 엔진은 줄 하나를 WAV 로 만든다.
 *
 * <p>실패는 셋으로 가른다. {@link Rejected} 는 엔진이 문장을 거절했다(400), {@link NotYet} 은 미리 만들 줄을 지금 무료로 만들 수
 * 없다(기다렸다 다시 본다). 그 밖의 {@link RuntimeException} 은 엔진을 쓸 수 없다(503). 줄을 끝내지 못했어도 유료로 만든 조각이 있으면
 * 이 셋 가운데 하나를 {@link Spent} 로 싸서 던진다.
 */
public interface VoiceEngine {

    /** voice-sets.json 의 고품질 목록 이름. */
    String id();

    /** 캐시 열쇠와 {@code reading_voice_cache.model} 에 쓰는 모델 이름. 엔진을 바꾸면 다른 엔진의 저장본은 적중하지 않는다. */
    String model();

    /** 자리(M1~M5·F1~F5)의 엔진 목소리. 모르는 자리면 {@code null}. */
    String voice(String preset);

    boolean configured();

    /**
     * 줄 하나를 24kHz·16bit·mono WAV 로 만든다.
     *
     * @param voice {@link #voice} 가 준 엔진 목소리
     * @param deadline 이 시각이 지나도록 끝나지 않을 호출은 하지 않는다
     */
    Voiced synthesize(String text, String voice, Purpose purpose, Instant deadline);

    /** 지금 들을 줄({@code NOW})은 유료 단계까지, 미리 만들 줄({@code AHEAD})은 무료 단계만 쓴다. */
    enum Purpose { NOW, AHEAD }

    /**
     * @param stage 만든 단계(cloud-voice.md 「엔진과 단계」), {@code reading_voice_cache.stage}
     * @param paid 유료 단계를 쓴 조각이 있는지. 아니면 Langfuse 기록의 비용을 0 으로 적는다(SOMA-1331)
     */
    record Voiced(byte[] wav, String stage, boolean paid) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Voiced voiced && Arrays.equals(wav, voiced.wav) && Objects.equals(stage, voiced.stage)
                    && paid == voiced.paid;
        }

        @Override
        public int hashCode() {
            return 31 * (31 * Arrays.hashCode(wav) + Objects.hashCode(stage)) + Boolean.hashCode(paid);
        }

        @Override
        public String toString() {
            return "Voiced[" + (wav == null ? 0 : wav.length) + " bytes, stage=" + stage + ", paid=" + paid + "]";
        }
    }

    /** 엔진이 문장을 거절했다. 다음 단계를 부르지 않았고, 같은 문장은 다시 보내도 거절된다. */
    final class Rejected extends RuntimeException {
        public Rejected(Throwable cause) {
            super("voice engine rejected the line", cause);
        }
    }

    /** 줄은 만들지 못했지만 유료로 만든 조각이 있다. 까닭은 {@link #failure}. */
    final class Spent extends RuntimeException {
        private final RuntimeException failure;

        public Spent(RuntimeException failure) {
            super("voice engine made only a part of the line", failure);
            this.failure = failure;
        }

        public RuntimeException failure() {
            return failure;
        }
    }

    /** 미리 만들 줄인데 지금 열린 무료 단계가 없거나 모두 실패했다. 무료 단계가 열리거나 지금 들을 줄이 되면 만든다. */
    final class NotYet extends RuntimeException {
        public NotYet(Throwable cause) {
            super("no free voice stage is open now", cause);
        }
    }
}
