package com.acttub.actingapi.account.profile.app;

import java.time.Instant;

/**
 * 매일 도는 계정 정리가 끝난 지 1년 지난 기록을 치우게 하는 포트. 구현은 그 표의 주인마다 하나씩 둔다 (ADR-017).
 *
 * <p>다른 행이 가리키거나 화면이 다시 읽는 기록은 대상이 아니다. 무엇을 남기는지는 구현이 적는다.
 */
public interface YearOldRecords {

    /** @return 지운 행 수 */
    int deleteBefore(Instant before);
}
