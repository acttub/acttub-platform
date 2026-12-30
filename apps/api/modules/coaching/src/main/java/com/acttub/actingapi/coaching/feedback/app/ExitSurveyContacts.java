package com.acttub.actingapi.coaching.feedback.app;

import java.time.Duration;
import java.time.Instant;

/**
 * 이탈 설문에 남긴 연락처 (practice.feedback). 설문은 이제 받지 않고, 전에 받은 행의 연락처를 비우는 일만 남았다.
 *
 * <p>연락처가 있는 행이 하나도 없으면 이 일도 지운다. 본문은 운영 피드백 조회가 계속 읽는다.
 */
public interface ExitSurveyContacts {

    /** 연락처를 들고 있는 기간. */
    Duration RETENTION = Duration.ofDays(90);

    /**
     * 접수한 지 {@link #RETENTION} 이 지난 설문의 연락처를 비운다.
     *
     * @return 이번에 비운 설문 수
     */
    int purgeExpired(Instant now);
}
