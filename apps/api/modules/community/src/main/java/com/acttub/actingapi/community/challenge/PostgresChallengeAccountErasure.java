package com.acttub.actingapi.community.challenge;

import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountErasure;
import com.acttub.actingapi.account.auth.AccountErasureStep;
import com.acttub.actingapi.account.auth.ClosingAccount;
import com.acttub.actingapi.account.auth.PendingSettlement;
import com.acttub.actingapi.account.profile.EntryMediaPurge;
import com.acttub.actingapi.library.video.VideoObjectCleanup;
import org.springframework.stereotype.Repository;

/**
 * 계정을 닫을 때 챌린지 자료를 정리한다 (specs/challenge 「챌린지 자료의 삭제·탈퇴」, account.withdraw).
 *
 * <p>참여작은 비공개로 내려 집계·표본에서 빠지고(다시 공개할 수 없다 — 공개 전환은 활성 계정만 된다), 개설한 챌린지는 주최자를
 * 비운다. 건 차단·받은 차단, 개인 북마크(저장), 받은 알림은 행째 지우고, AI 리포트는 본문·비교 자료를 파기해 생성 이력만
 * 남긴다(90일 뒤 매시 일이 지운다). 진행 중인 리포트 생성은 {@link AccountErasureStep#AI_JOBS} 자리가 닫는다. 남긴 좋아요·댓글은
 * 남아 "탈퇴한 사용자"로 보인다. 보관 동의가 없으면 참여작의 모자이크본·공유 프레임 객체도 지운다({@link EntryMediaPurge}).
 * 밀린 마감 집계는 계정이 아직 활성일 때 {@link #settleBeforeDeactivation}에서 먼저 한다.
 *
 * <p>트랜잭션을 열지 않는다 — 계정을 닫는 트랜잭션에 참여한다.
 */
@Repository
class PostgresChallengeAccountErasure implements AccountErasure, PendingSettlement, EntryMediaPurge {
    private final ChallengeJpaRepository challenges;
    private final ChallengeSettlement settlement;
    private final ChallengeEntryJpaRepository entries;
    private final VideoObjectCleanup cleanups;

    PostgresChallengeAccountErasure(ChallengeJpaRepository challenges, ChallengeSettlement settlement,
            ChallengeEntryJpaRepository entries, VideoObjectCleanup cleanups) {
        this.challenges = challenges;
        this.settlement = settlement;
        this.entries = entries;
        this.cleanups = cleanups;
    }

    @Override
    public void settleBeforeDeactivation(UUID userId, Instant now) {
        challenges.dueWithEntryOf(userId, now).forEach(id -> settlement.settle(id, now));
    }

    @Override
    public Set<AccountErasureStep> steps() {
        return EnumSet.of(AccountErasureStep.CHALLENGE);
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        UUID userId = account.userId();
        List<UUID> scheduled = account.retainMedia() ? List.of() : purgeOf(userId, account.now());
        challenges.clearHost(userId);
        challenges.deleteBlocks(userId);
        challenges.deleteSaves(userId);
        challenges.deleteNotifications(userId);
        challenges.hideEntries(userId, account.now());
        challenges.purgeReports(userId, account.now());
        return scheduled;
    }

    /** 탈퇴와 보관 기한 뒤 파기가 함께 쓴다. users 행을 잡은 상태라 늦게 만들어진 파일은 워커가 정리한다. */
    @Override
    public List<UUID> purgeOf(UUID userId, Instant now) {
        Set<String> keys = new LinkedHashSet<>();
        for (var entry : entries.mediaKeys(userId)) {
            if (entry.mosaicKey() != null) keys.add(entry.mosaicKey());
            keys.addAll(List.of(entry.shareFrameKeys()));
        }
        return keys.isEmpty() ? List.of() : List.of(cleanups.scheduleObjectDelete(userId, List.copyOf(keys), now, now));
    }
}
