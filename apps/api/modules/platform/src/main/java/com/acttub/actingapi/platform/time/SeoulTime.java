package com.acttub.actingapi.platform.time;

import java.time.ZoneId;

/**
 * 날짜를 세는 시간대. 하루 한도, 알림의 조용한 시간, 결제일, 만 나이처럼 날짜가 바뀌는 때는 폰이나 서버의 시간대와 무관하게 모두 한국 시각이다.
 */
public final class SeoulTime {
    public static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private SeoulTime() {
    }
}
