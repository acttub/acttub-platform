package com.acttub.actingapi.billing.invite;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import com.acttub.actingapi.account.auth.AccountFacts;
import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.billing.billing.ProGrants;
import com.acttub.actingapi.coaching.coach.NotedPractices;
import com.acttub.actingapi.reading.reading.CompletedReadings;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 친구 초대 장부(V107, SOMA-865). 자기 표 둘({@code invite_codes}·{@code invite_redemptions})은 HQL 이 기본이고, PostgreSQL 의미가
 * 필요한 문장(코드 붙이기의 {@code ON CONFLICT … RETURNING}, 지급 시각 채우기의 {@code UPDATE … RETURNING})만 native 다
 * (CONTRACT §5-2). 코드 넣기의 {@code on conflict do nothing} 은 HQL 이다.
 *
 * <p>남의 표는 주인의 Port 로만 닿는다(ADR-040): 계정 행 잠금은 {@link AccountRowLock}, 가입 시각·활성 회원 판정은
 * {@link AccountFacts}, 「센 연습」은 {@link CompletedReadings}·{@link NotedPractices}, Pro 기간은 {@link ProGrants}. Port 들은
 * 트랜잭션을 열지 않으므로 지급 시각 채우기와 Pro 기간 넣기가 이 저장소의 한 트랜잭션에 든다 — 커밋 뒤에 따로 넣다 실패하면
 * 보상이 사라지기 때문이다. 월 상한은 초대한 사람의 계정 행을 잡아야 동시 지급에서도 넘지 않는다.
 */
@Repository
class InviteLedger {
    static final String GRANT_REASON = "friend_invite";

    private final InviteRepository invites;
    private final TransactionTemplate transaction;
    private final AccountRowLock accountRows;
    private final AccountFacts accounts;
    private final CompletedReadings readings;
    private final NotedPractices notes;
    private final ProGrants grants;

    InviteLedger(InviteRepository invites, PlatformTransactionManager transactionManager,
            AccountRowLock accountRows, AccountFacts accounts, CompletedReadings readings, NotedPractices notes,
            ProGrants grants) {
        this.invites = invites;
        this.transaction = new TransactionTemplate(transactionManager);
        this.accountRows = accountRows;
        this.accounts = accounts;
        this.readings = readings;
        this.notes = notes;
        this.grants = grants;
    }

    public Optional<String> findCode(UUID userId) {
        return transaction.execute(tx -> invites.findCode(userId));
    }

    public Optional<String> attachCode(UUID userId, String code) {
        return transaction.execute(tx -> invites.attachCode(userId, code));
    }

    public State state(UUID userId, Instant now) {
        return transaction.execute(tx -> {
            Optional<Instant> signedUpAt = accounts.signedUpAt(userId);
            if (signedUpAt.isEmpty()) {
                return null;
            }
            List<Instant> rewardedAt = invites.rewardTimes(userId);
            boolean redeemed = !rewardedAt.isEmpty();
            boolean rewarded = redeemed && rewardedAt.getFirst() != null;
            int rewardCount = grants.count(userId, GRANT_REASON);
            return new State(signedUpAt.get(), redeemed, rewarded, rewardCount,
                    rewardCount == 0 ? null : grants.grantedUntil(userId, now));
        });
    }

    public RedeemOutcome redeem(UUID inviteeId, String code, Instant now, Duration window) {
        return transaction.execute(tx -> {
            // 넣는 사람의 계정 행을 잡아 같은 사람의 동시 요청과 탈퇴를 줄 세운다.
            if (!accountRows.lockActive(inviteeId)) {
                return RedeemOutcome.ACCOUNT_INACTIVE;
            }
            if (invites.redemption(inviteeId).isPresent()) {
                return RedeemOutcome.ALREADY_REDEEMED;
            }
            Instant windowStart = now.minus(window);
            boolean inWindow = accounts.signedUpAt(inviteeId).map(at -> at.isAfter(windowStart)).orElse(false);
            if (!inWindow) {
                return RedeemOutcome.WINDOW_CLOSED;
            }
            // 탈퇴·게스트의 코드는 없는 코드와 같다.
            Optional<UUID> inviter = invites.owner(code).filter(accounts::activeMember);
            if (inviter.isEmpty()) {
                return RedeemOutcome.CODE_NOT_FOUND;
            }
            UUID inviterId = inviter.get();
            if (inviterId.equals(inviteeId)) {
                return RedeemOutcome.OWN_CODE;
            }
            invites.redeem(inviteeId, inviterId, code, now);
            return RedeemOutcome.REDEEMED;
        });
    }

    /**
     * 「센 연습」은 practice.days 와 같은 정의다: 그 사람의 완료한 리딩 회차, 또는 대화에 노트가 남은 코칭 회차. 코칭 회차의 주인은
     * 묻지 않는다 — 부르는 쪽({@code ConversationClosedListener})이 그 회차의 주인으로 부른다. 두 판정 모두 한번 참이면 계속
     * 참이라, 지급 시각 채우기 앞에서 따로 물어도 결과가 같다.
     */
    public Optional<Reward> rewardIfCounted(UUID inviteeId, Practice practice, UUID practiceId, Instant now,
            Instant monthStart, int inviterCap) {
        return transaction.execute(tx -> {
            boolean counted = practice == Practice.READING
                    ? readings.completed(inviteeId, practiceId)
                    : notes.noted(practiceId);
            if (!counted || !lockBoth(inviteeId)) {
                return Optional.empty();
            }
            // 지급 시각을 채운 쪽만 지급한다 — 같은 줄의 동시 갱신은 행 잠금으로 줄 서고, 뒤에 온 쪽은 0행이다.
            Optional<Tuple> claimed = invites.claimReward(inviteeId, now.atOffset(ZoneOffset.UTC));
            if (claimed.isEmpty()) {
                return Optional.empty();
            }
            UUID inviterId = claimed.get().get("inviter_id", UUID.class);
            UUID rewardedInviter = inviterId != null && inviterUnderCap(inviterId, monthStart, inviterCap) ? inviterId : null;
            if (rewardedInviter != null) {
                invites.markInviterRewarded(inviteeId);
                grants.grantMonth(rewardedInviter, GRANT_REASON, now);
            }
            grants.grantMonth(inviteeId, GRANT_REASON, now);
            return Optional.of(new Reward(inviteeId, rewardedInviter));
        });
    }

    /**
     * 두 사람의 계정 행을 먼저 잡는다(id 순) — 서로를 초대한 두 사람의 보상이 겹쳐도 서로를 기다리지 않는다
     * (apps/api/CONTRACT.md §5-2).
     *
     * @return 아직 지급하지 않은 초대가 있으면 참
     */
    private boolean lockBoth(UUID inviteeId) {
        List<UUID> inviters = invites.pendingInviters(inviteeId);
        Stream.concat(Stream.of(inviteeId), inviters.stream().filter(Objects::nonNull))
                .sorted().forEach(accountRows::lockRow);
        return !inviters.isEmpty();
    }

    /**
     * 초대한 사람이 지금 받을 수 있는가 — 활성 회원이고 이번 달 받은 보상이 상한보다 적다. 그 사람의 계정 행을 잡아 같은 사람에게
     * 동시에 가는 지급을 줄 세운다(세기와 표시가 한 줄로 선다).
     *
     * <p>받은 보상은 초대받은 사람의 기록이 아니라 이 사람이 받은 Pro 기간으로 센다. 초대받은 사람이 탈퇴하면 그 기록은 지워지기
     * 때문이다. 이 사람이 초대받아서 받은 한 번은 뺀다.
     */
    private boolean inviterUnderCap(UUID inviterId, Instant monthStart, int cap) {
        if (!accountRows.lockActive(inviterId) || !accounts.activeMember(inviterId)) {
            return false;
        }
        long asInvitee = invites.receivedAsInvitee(inviterId, monthStart);
        return grants.countSince(inviterId, GRANT_REASON, monthStart) - asInvitee < cap;
    }

    /** 지급을 부른 연습의 갈래. 갈래마다 「센 연습」 판정이 다르다(practice.days 와 같은 정의). */
    enum Practice {
        /** {@code reading_sessions.status='completed'} */
        READING,
        /** 대화에 노트({@code coach_notes})가 남은 코칭 */
        COACHING
    }

    enum RedeemOutcome {
        REDEEMED,
        ALREADY_REDEEMED,
        WINDOW_CLOSED,
        CODE_NOT_FOUND,
        OWN_CODE,
        /** 넣은 사람의 계정이 활성이 아니다(요청 사이에 탈퇴). */
        ACCOUNT_INACTIVE
    }

    /**
     * @param signedUpAt 가입 시각
     * @param redeemed 코드를 넣었음
     * @param rewarded 초대받은 사람으로 보상을 받았음
     * @param rewardCount 친구 초대로 받은 Pro 기간 수(초대한 사람·받은 사람 모두)
     * @param proUntil 초대 보상을 받은 사람의 Pro 기간이 끝나는 때. 받은 적이 없거나 이미 끝났으면 null
     */
    record State(Instant signedUpAt, boolean redeemed, boolean rewarded, int rewardCount, Instant proUntil) {
    }

    /** @param inviterId 초대한 사람이 보상을 받았으면 그 사람, 아니면(월 상한·탈퇴) null */
    record Reward(UUID inviteeId, UUID inviterId) {
    }
}
