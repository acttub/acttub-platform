package com.acttub.actingapi.notification.push.app;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** 영수증을 읽을 ticket 의 장부(SOMA-1238). 남기는 쪽은 {@link SentPushTickets} 다. 메서드마다 따로 커밋한다. */
public interface PushTicketRepository {

    /**
     * {@code sentBefore} 이전에 보냈고 아무도 잡고 있지 않은(잡은 시각이 {@code now} 이전에 끝난) ticket 을 오래된 것부터
     * {@code limit} 개 잡는다. 잡은 ticket 은 {@code claimedUntil} 까지 다른 회차가 잡지 않는다 — 여러 프로세스가 함께 돌아도 한
     * ticket 은 한쪽만 읽는다.
     */
    List<PendingTicket> claimDue(Instant sentBefore, Instant now, Instant claimedUntil, int limit);

    /** 다 본 ticket 을 지운다. 없는 것은 조용히 지나간다. */
    void forget(Collection<String> ticketIds);

    /** {@code sentBefore} 이전에 보낸 ticket 을 지운다. Expo 가 이미 영수증을 지운 것들이다. @return 지운 수 */
    int forgetSentBefore(Instant sentBefore);

    /**
     * "등록되지 않은 기기"로 답이 온 토큰 행을 지운다({@link PushTokenRepository#unregister} 와 같은 뜻). 그 ticket 을 보낸 뒤
     * 다시 등록된 토큰은 남긴다 — 다시 등록됐다는 것은 그 기기가 다시 받을 수 있다는 뜻이다. 토큰 행이 지워지면 그 토큰의
     * ticket 도 함께 지워진다.
     */
    void unregisterUnlessRenewed(UUID pushTokenId, Instant sentAt);

    /** 영수증을 기다리는 ticket. */
    record PendingTicket(String ticketId, UUID pushTokenId, Instant sentAt) {
    }
}
