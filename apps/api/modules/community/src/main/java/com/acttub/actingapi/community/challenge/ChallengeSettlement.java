package com.acttub.actingapi.community.challenge;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.ChallengeRankingState;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

/**
 * 종료 랭킹 (challenge.browse). 마감 뒤 첫 변경이나 매시 도는 일이 챌린지 행을 잠그고 마감 집계를 한 번 한다 —
 * 삭제되지 않은 참여작마다 그 시점 좋아요 수와 참가 자격을 저장한다. 순위는 확인 중인 참여작과 review 챌린지가
 * 없을 때 한 번에 매긴다(pending → final). 부르는 쪽의 트랜잭션에 참여한다.
 */
@Component
class ChallengeSettlement {
    private final ChallengeJpaRepository challenges;
    private final NotificationEvents events;

    ChallengeSettlement(ChallengeJpaRepository challenges, NotificationEvents events) {
        this.challenges = challenges;
        this.events = events;
    }

    /** 챌린지 행을 잠근 뒤 마감이 지났고 아직 집계 전이면 집계하고, 집계 중이면 확정을 시도한다. */
    void settle(UUID challengeId, Instant now) {
        var locked = challenges.lockDeadline(challengeId);
        if (locked.isEmpty()) return;
        ChallengeRankingState state = locked.get().rankingState();
        if (state == null && !now.isBefore(locked.get().endsAt())) {
            aggregate(challengeId, now);
            state = ChallengeRankingState.PENDING;
        }
        if (state == ChallengeRankingState.PENDING) confirm(challengeId, now);
    }

    /** 집계 전이면 잠그고 집계만 한다(읽기가 부른다 — 확정 시도는 변경·운영 처리·매시 일이 한다). */
    void aggregateIfDue(UUID challengeId, Instant now) {
        if (challenges.dueForAggregation(challengeId, now).isPresent()) settle(challengeId, now);
    }

    /** 매시 도는 일의 대상 — 집계가 밀렸거나 확정을 기다리는 챌린지. */
    List<UUID> waiting(Instant now) {
        return challenges.waitingForSettlement(now, Limit.of(200));
    }

    private void aggregate(UUID challengeId, Instant now) {
        challenges.aggregate(challengeId, now.atOffset(ZoneOffset.UTC));
        challenges.markAggregated(challengeId);
        // 삭제되지 않은 참여작을 가진 사람마다 종료 알림 하나(챌린지당 한 번, 참여작이 여럿이어도 하나).
        challenges.activeParticipants(challengeId).forEach(user -> events.record(user,
                "challenge_ended", null, challengeId, null, null, "ended:" + challengeId, now));
    }

    private void confirm(UUID challengeId, Instant now) {
        if (challenges.confirmationBlocked(challengeId).isPresent()) return;
        challenges.rankEntries(challengeId, now.atOffset(ZoneOffset.UTC));
        challenges.markFinal(challengeId, now);
    }
}
