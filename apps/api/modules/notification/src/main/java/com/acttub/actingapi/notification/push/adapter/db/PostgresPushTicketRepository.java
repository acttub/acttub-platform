package com.acttub.actingapi.notification.push.adapter.db;

import static com.acttub.actingapi.platform.persistence.NativeTuples.list;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.acttub.actingapi.notification.push.app.PushTicketRepository;
import com.acttub.actingapi.notification.push.app.SentPushTickets;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 영수증을 읽을 ticket 의 장부({@code push_tickets}, V112, SOMA-1238). */
@Repository
class PostgresPushTicketRepository implements SentPushTickets, PushTicketRepository {
    private final EntityManager entityManager;
    private final TransactionTemplate transaction;
    /** 남기기는 발송 뒤에 붙는 일이라 부르는 쪽의 트랜잭션과 섞지 않는다 — 실패해도 그쪽을 되돌리지 않는다. */
    private final TransactionTemplate separate;

    PostgresPushTicketRepository(EntityManager entityManager, PlatformTransactionManager transactionManager) {
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
        this.separate = new TransactionTemplate(transactionManager);
        this.separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 토큰으로 행을 찾아 묶는다. 그사이 지워진 토큰은 0행이다. {@code sent_at} 은 싣지 않아 DB 기본값(now())이 들어간다. */
    @Override
    public void record(List<SentPushTickets.Ticket> tickets) {
        if (tickets.isEmpty()) {
            return;
        }
        separate.executeWithoutResult(status -> {
            for (SentPushTickets.Ticket ticket : tickets) {
                entityManager.createQuery("""
                                insert into PushTicketEntity (ticketId, pushTokenId)
                                select :ticketId, token.id from PushTokenEntity token where token.token = :token
                                on conflict do nothing
                                """)
                        .setParameter("ticketId", ticket.id())
                        .setParameter("token", ticket.token())
                        .executeUpdate();
            }
        });
    }

    /** 행 잠금(SKIP LOCKED)과 {@code RETURNING} 이 한 문장이라 native 다(apps/api/CONTRACT.md §5-2). */
    @Override
    public List<PendingTicket> claimDue(Instant sentBefore, Instant now, Instant claimedUntil, int limit) {
        return transaction.execute(status -> list(entityManager.createNativeQuery("""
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
                        """, Tuple.class)
                .setParameter("sentBefore", utc(sentBefore))
                .setParameter("now", utc(now))
                .setParameter("claimedUntil", utc(claimedUntil))
                .setParameter("limit", limit)).stream()
                .map(row -> new PendingTicket(
                        row.get("ticket_id", String.class),
                        row.get("push_token_id", UUID.class),
                        row.get("sent_at", Instant.class)))
                .toList());
    }

    @Override
    public void forget(Collection<String> ticketIds) {
        if (ticketIds.isEmpty()) {
            return;
        }
        transaction.executeWithoutResult(status -> entityManager
                .createQuery("delete from PushTicketEntity ticket where ticket.ticketId in :ids")
                .setParameter("ids", ticketIds)
                .executeUpdate());
    }

    @Override
    public int forgetSentBefore(Instant sentBefore) {
        Integer forgotten = transaction.execute(status -> entityManager
                .createQuery("delete from PushTicketEntity ticket where ticket.sentAt < :sentBefore")
                .setParameter("sentBefore", sentBefore)
                .executeUpdate());
        return Objects.requireNonNullElse(forgotten, 0);
    }

    /** 토큰 행을 지우면 그 토큰의 ticket 은 외래 키({@code ON DELETE CASCADE})가 함께 지운다. */
    @Override
    public void unregisterUnlessRenewed(UUID pushTokenId, Instant sentAt) {
        transaction.executeWithoutResult(status -> entityManager
                .createQuery("delete from PushTokenEntity token where token.id = :id and token.updatedAt <= :sentAt")
                .setParameter("id", pushTokenId)
                .setParameter("sentAt", sentAt)
                .executeUpdate());
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
