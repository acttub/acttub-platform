package com.acttub.actingapi.coaching.practice;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountErasure;
import com.acttub.actingapi.account.auth.AccountErasureStep;
import com.acttub.actingapi.account.auth.ClosingAccount;
import com.acttub.actingapi.account.transfer.PracticeOwnership;
import org.springframework.stereotype.Repository;

/**
 * 게스트 연습을 회원에게 넘기고, 탈퇴할 때 지운 연습의 뒤처리를 한다 (account.withdraw).
 *
 * <p>앞서 지운 연습의 무료 횟수 표시와 보상형 광고로 받은 코칭 1회의 기록은 지우고, 보관 동의가 없으면 지운 연습에서 남겨 둔 영상도 지금 파기한다. 회차
 * ({@code practices})의 행은 사람과 끊어 남긴다 — 지우지 않는다.
 *
 * <p>트랜잭션을 열지 않는다 — 이관과 탈퇴를 요청한 쪽의 트랜잭션에 참여한다.
 */
@Repository
class PostgresPracticeAccountErasure implements AccountErasure, PracticeOwnership {

    private final PracticeJpaRepository practices;
    private final CoachingRewardRepository rewards;
    private final DeletedPracticeVideoPurge deletedVideos;

    PostgresPracticeAccountErasure(PracticeJpaRepository practices, CoachingRewardRepository rewards,
            DeletedPracticeVideoPurge deletedVideos) {
        this.practices = practices;
        this.rewards = rewards;
        this.deletedVideos = deletedVideos;
    }

    /** 분석·대화·노트는 회차를 따라간다. */
    @Override
    public void reassign(UUID from, UUID to) {
        practices.reassign(from, to);
    }

    @Override
    public Set<AccountErasureStep> steps() {
        return EnumSet.of(AccountErasureStep.DELETED_PRACTICES);
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        deletedVideos.forgetMarksOf(account.userId());
        // 보상형 광고로 받은 코칭 1회(SOMA-1067, V106)의 기록도 행째 지운다 — 그날 한도를 세는 데만 쓰는 값이다.
        rewards.deleteOf(account.userId());
        return account.retainMedia() ? List.of() : deletedVideos.purgeAllOf(account.userId(), account.now());
    }
}
