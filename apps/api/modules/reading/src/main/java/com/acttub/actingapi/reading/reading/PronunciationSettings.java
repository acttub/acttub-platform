package com.acttub.actingapi.reading.reading;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

/**
 * 리딩 발음 보고서(SOMA-606)를 켜는 조건. 켜져 있으면 Pro 회원과 허용 사용자 목록(팀 확인용)에게 연다 — Pro 판정은
 * {@link PronunciationReportService} 가 한다. 채점 서비스 주소가 없으면 꺼진 것과 같다.
 */
class PronunciationSettings {
    private final boolean enabled;
    private final Set<UUID> allowedUsers;
    private final String scorerUrl;
    private final Duration lease;
    private final int maxAttempts;

    /**
     * @param scorerUrl 채점 서비스(apps/pron) 주소. 예: {@code http://pron:8000}
     */
    PronunciationSettings(boolean enabled, Set<UUID> allowedUsers, String scorerUrl, Duration lease,
            int maxAttempts) {
        this.enabled = enabled;
        this.allowedUsers = allowedUsers;
        this.scorerUrl = scorerUrl;
        this.lease = lease;
        this.maxAttempts = maxAttempts;
    }

    String scorerUrl() {
        return scorerUrl;
    }

    Duration lease() {
        return lease;
    }

    int maxAttempts() {
        return maxAttempts;
    }

    public boolean running() {
        return enabled && scorerUrl != null && !scorerUrl.isBlank();
    }

    /** 허용 사용자 목록에 있는가. Pro 여부는 보지 않는다. */
    public boolean allows(UUID userId) {
        return running() && allowedUsers.contains(userId);
    }
}
