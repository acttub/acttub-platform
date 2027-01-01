package com.acttub.actingapi.reading.reading;

import java.time.Duration;

/**
 * 리딩 녹음 서버 다시 받아쓰기를 켜는 조건과 한도.
 */
class RetranscribeSettings {
    private final boolean enabled;
    private final double minPeakDb;
    private final int dailyLimit;
    private final int maxDurationMs;
    private final int minDurationMs;
    private final Duration lease;
    private final int maxAttempts;

    /**
     * @param enabled 꺼져 있으면 줄 세우지도 처리하지도 않는다
     * @param minPeakDb 녹음의 순간 최댓값(dBFS)이 이보다 작으면 말하지 않은 것으로 보고 모델에 보내지 않는다
     * @param dailyLimit 하루(한국 날짜)에 받아쓰기 모델을 부를 수 있는 최대 횟수. 넘으면 다음 날로 미룬다
     * @param maxDurationMs 이보다 긴 녹음은 보내지 않는다(대사를 못 하고 기다린 소리가 대부분이다)
     * @param minDurationMs 이보다 짧은 녹음은 보내지 않는다(11/4 운영 실패 30건의 중간 길이가 2.3초였고, 대부분 말이 없었다)
     */
    RetranscribeSettings(boolean enabled, double minPeakDb, int dailyLimit, int maxDurationMs, int minDurationMs,
            Duration lease, int maxAttempts) {
        this.enabled = enabled;
        this.minPeakDb = minPeakDb;
        this.dailyLimit = dailyLimit;
        this.maxDurationMs = maxDurationMs;
        this.minDurationMs = minDurationMs;
        this.lease = lease;
        this.maxAttempts = maxAttempts;
    }

    boolean enabled() {
        return enabled;
    }

    double minPeakDb() {
        return minPeakDb;
    }

    int dailyLimit() {
        return dailyLimit;
    }

    int maxDurationMs() {
        return maxDurationMs;
    }

    int minDurationMs() {
        return minDurationMs;
    }

    Duration lease() {
        return lease;
    }

    int maxAttempts() {
        return maxAttempts;
    }
}
