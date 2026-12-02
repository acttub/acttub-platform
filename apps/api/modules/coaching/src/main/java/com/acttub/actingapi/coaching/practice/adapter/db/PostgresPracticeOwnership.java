package com.acttub.actingapi.coaching.practice.adapter.db;

import java.util.UUID;

import com.acttub.actingapi.account.transfer.app.PracticeOwnership;
import org.springframework.stereotype.Repository;

/** 게스트의 연습을 회원에게 넘긴다. 옛 연습도 회차 행으로 옮겨 있어 회차만 옮기면 된다. */
@Repository
class PostgresPracticeOwnership implements PracticeOwnership {
    private final PracticeJpaRepository practices;

    PostgresPracticeOwnership(PracticeJpaRepository practices) {
        this.practices = practices;
    }

    /**
     * 분석·대화·노트는 연습 행에 매달려 함께 따라간다.
     *
     * <p>⚠ <b>트랜잭션을 따로 열지 않는다.</b> {@code REQUIRES_NEW} 로 열면 이관의 트랜잭션과 따로 커밋돼,
     * 이관이 도중에 실패해도 연습만 회원에게 넘어간 채로 남는다. 부르는 쪽에 트랜잭션이 없으면
     * {@code executeUpdate} 가 거절한다.
     */
    @Override
    public void reassign(UUID from, UUID to) {
        practices.reassign(from, to);
    }
}
