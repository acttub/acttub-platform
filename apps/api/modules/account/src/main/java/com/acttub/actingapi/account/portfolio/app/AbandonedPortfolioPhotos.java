package com.acttub.actingapi.account.portfolio.app;

import java.time.Instant;

/**
 * 매일 도는 계정 정리가 올리다 만 포트폴리오 사진을 치우게 한다 (account.portfolio).
 *
 * <p>같은 회원이 다음 사진을 올리면 그때 치워진다. 다시 올리지 않는 회원의 것은 이 정리가 치운다.
 */
public interface AbandonedPortfolioPhotos {

    /**
     * 시한이 {@code expiredBefore} 이전인 올리기의 행을 지우고 객체 삭제를 같은 트랜잭션에서 정리 장부에 올린다. 회원마다
     * 따로 커밋한다.
     */
    void discardAbandoned(Instant expiredBefore, Instant now);
}
