package com.acttub.actingapi.reading.reading;

import java.time.Duration;

/**
 * 리딩 발음 보고서(SOMA-606)의 설정. 채점 서비스 주소가 있으면 켜지고 Pro 회원에게 연다 — Pro 판정은
 * {@link PronunciationReportService} 가 한다.
 *
 * @param scorerUrl 채점 서비스(apps/pron) 주소. 예: {@code http://pron:8000}
 */
record PronunciationSettings(String scorerUrl, Duration lease, int maxAttempts) {

    boolean running() {
        return scorerUrl != null && !scorerUrl.isBlank();
    }
}
