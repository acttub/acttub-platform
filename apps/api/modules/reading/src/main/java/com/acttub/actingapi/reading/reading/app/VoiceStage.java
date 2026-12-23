package com.acttub.actingapi.reading.reading.app;

import java.time.Duration;
import java.time.Instant;

import com.acttub.actingapi.platform.observability.ExternalFailure;

/** S3 Pro 의 단계 하나(cloud-voice.md 「엔진과 단계」의 표). 부르는 곳과 키가 단계마다 다르고 모델·목소리는 같다. */
public interface VoiceStage {

    /** {@code reading_voice_cache.stage} 에 적는 이름. */
    String name();

    /** 유료 단계는 지금 들을 줄에만 쓴다. */
    boolean paid();

    /** 서버에서 동시에 보내는 상한. 0 이면 없다. 다 차 있으면 그 조각은 이 단계를 닫지 않고 건너뛴다. */
    int maxInFlight();

    /**
     * 조각 하나를 만든다.
     *
     * @param voice Fish 목소리 id
     * @param timeout 응답 몸통까지 받는 시간 제한
     * @return 24kHz·16bit·mono PCM
     * @throws Failure 단계가 만들지 못했다
     */
    byte[] synthesize(String text, String voice, Duration timeout);

    /** 단계가 만들지 못했다. 다음 단계로 갈지와 이 단계를 얼마나 닫을지는 {@link S3ProVoiceEngine} 의 처리표가 정한다. */
    final class Failure extends RuntimeException implements ExternalFailure {
        private final int status;
        private final Instant resetAt;

        /**
         * @param status 응답 상태. 시간 초과·연결 실패·빈 응답·풀 수 없는 소리는 0
         * @param resetAt 응답이 알려 준 한도 초기화 시각. 없으면 {@code null}
         */
        public Failure(int status, Instant resetAt) {
            this("voice stage", status, resetAt, null);
        }

        /** 메시지에는 단계 이름과 상태만 싣는다 — 키·요청 머리는 싣지 않는다. */
        public Failure(String stage, int status, Instant resetAt, Throwable cause) {
            super(stage + " failed with status " + status, cause);
            this.status = status;
            this.resetAt = resetAt;
        }

        public int status() {
            return status;
        }

        public Instant resetAt() {
            return resetAt;
        }
    }
}
