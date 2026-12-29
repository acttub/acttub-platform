package com.acttub.actingapi.coaching.practice;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountFacts;
import com.acttub.actingapi.account.auth.AccountRowLock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 광고 보상은 회차 시작과 같은 계정 행을 잠근 뒤 오늘의 지급 건수를 센다. */
@Service
class CoachingRewards {
    private final CoachingRewardRepository rewards;
    private final PracticeJpaRepository practices;
    private final AccountRowLock accountRows;
    private final AccountFacts accounts;

    CoachingRewards(CoachingRewardRepository rewards, PracticeJpaRepository practices,
            AccountRowLock accountRows, AccountFacts accounts) {
        this.rewards = rewards;
        this.practices = practices;
        this.accountRows = accountRows;
        this.accounts = accounts;
    }

    int grantedSince(UUID userId, Instant since) {
        return (int) rewards.grantedSince(userId, since);
    }

    int sessionsSince(UUID userId, Instant since) {
        return (int) practices.sessionsSince(userId, since.atOffset(ZoneOffset.UTC));
    }

    boolean granted(UUID userId, UUID requestId) {
        return rewards.granted(userId, requestId);
    }

    @Transactional
    public Grant grant(NewReward reward, Instant since, int dailyLimit, Instant now) {
        UUID userId = reward.userId();
        if (!accountRows.lockActive(userId) || !accounts.activeMember(userId)) return Grant.NO_USER;
        if (rewards.seen(reward.transactionId(), userId, reward.requestId())) return Grant.DUPLICATE;
        if (grantedSince(userId, since) >= dailyLimit) return Grant.CAPPED;
        return rewards.insert(reward.transactionId(), userId, reward.requestId(), now) == 1
                ? Grant.GRANTED : Grant.DUPLICATE;
    }

    record NewReward(String transactionId, UUID userId, UUID requestId) {
    }

    enum Grant {
        GRANTED,
        /** 같은 시청(transaction_id)이나 같은 요청 id 가 이미 지급됐다. */
        DUPLICATE,
        /** 오늘 상한을 이미 채웠다. */
        CAPPED,
        /** 그런 사용자가 없거나 활성이 아니다(탈퇴가 먼저 계정 행을 잡았다). */
        NO_USER
    }
}
