package com.acttub.actingapi.notification.push;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountErasure;
import com.acttub.actingapi.account.auth.AccountErasureStep;
import com.acttub.actingapi.account.auth.ClosingAccount;
import com.acttub.actingapi.account.transfer.PushRecords;
import org.springframework.stereotype.Repository;

/**
 * 계정을 닫거나 게스트를 이전할 때 푸시 토큰과 푸시 기록 둘을 지운다 (account.withdraw).
 *
 * <p>연습 알림 보낸 기록(V47)과 푸시를 눌러 연 기록(V72)은 사람과 끊어 남기지 않고 지운다. 영수증을 기다리는 ticket(V112)은
 * 토큰 행을 외래 키({@code ON DELETE CASCADE})로 가리켜 토큰과 함께 지워진다.
 *
 * <p>트랜잭션을 열지 않는다 — 호출한 쪽의 트랜잭션에 참여한다.
 */
@Repository
class PostgresPushAccountErasure implements AccountErasure, PushRecords {
    private final PracticeReminderSendJpaRepository sends;
    private final PushOpenRepository opens;
    private final PushTokenJpaRepository tokens;

    PostgresPushAccountErasure(PracticeReminderSendJpaRepository sends, PushOpenRepository opens,
            PushTokenJpaRepository tokens) {
        this.sends = sends;
        this.opens = opens;
        this.tokens = tokens;
    }

    @Override
    public Set<AccountErasureStep> steps() {
        return EnumSet.of(AccountErasureStep.PUSH);
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        discard(account.userId());
        return List.of();
    }

    @Override
    public void discardTransferredGuest(UUID guestId) {
        discard(guestId);
    }

    private void discard(UUID userId) {
        sends.deleteForUser(userId);
        opens.deleteForUser(userId);
        tokens.deleteForUser(userId);
    }
}
