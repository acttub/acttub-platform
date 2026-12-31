package com.acttub.actingapi.notification.push;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 발송 뒤의 기록만 별도로 커밋한다. 조회와 정리는 한 문장씩 커밋하고 Expo 호출은 그 사이에 한다. */
interface PushTicketRepository extends Repository<PushTicketEntity, String> {
    record Ticket(String id, String token) {}
    record PendingTicket(String ticketId, UUID pushTokenId, Instant sentAt) {}

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    default void record(List<Ticket> tickets) {
        for (Ticket ticket : tickets) {
            insert(ticket.id(), ticket.token());
        }
    }

    /** 그사이 지워진 토큰은 건너뛴다. 보낸 시각은 DB 기본값이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into PushTicketEntity (ticketId, pushTokenId)
            select :ticketId, token.id from PushTokenEntity token where token.token = :token
            on conflict do nothing
            """)
    void insert(String ticketId, String token);

    /** 여러 프로세스가 같은 영수증을 읽지 않도록 오래된 순으로 잠그고 한 문장에서 선점한다. */
    @Transactional
    @NativeQuery("""
            WITH due AS (
                SELECT ticket_id
                FROM push_tickets
                WHERE sent_at <= :sentBefore AND (claimed_until IS NULL OR claimed_until <= :now)
                ORDER BY sent_at
                LIMIT :limit
                FOR UPDATE SKIP LOCKED
            ), claimed AS (
                UPDATE push_tickets ticket SET claimed_until=:claimedUntil
                FROM due
                WHERE ticket.ticket_id=due.ticket_id
                RETURNING ticket.ticket_id, ticket.push_token_id, ticket.sent_at
            )
            SELECT ticket_id, push_token_id, sent_at FROM claimed ORDER BY sent_at
            """)
    List<PendingTicket> claimDue(Instant sentBefore, Instant now, Instant claimedUntil, int limit);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PushTicketEntity ticket where ticket.ticketId in :ids")
    void forget(Collection<String> ids);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PushTicketEntity ticket where ticket.sentAt < :sentBefore")
    int forgetSentBefore(Instant sentBefore);

    /** 다시 등록한 토큰은 남긴다. 지운 토큰의 ticket은 외래 키로 함께 지워진다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PushTokenEntity token where token.id = :id and token.updatedAt <= :sentAt")
    void unregisterUnlessRenewed(UUID id, Instant sentAt);
}
