package com.acttub.actingapi.notification.push.schema;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Expo 가 받아 간 푸시의 ticket(V112, SOMA-1238). 기록(HQL insert … select … on conflict do nothing)과 다 본 ticket 지우기가 이
 * 매핑으로 쓴다. 영수증을 읽을 ticket 을 잡는 문장은 행 잠금과 {@code RETURNING} 이라 native 다.
 */
@Entity
@Table(name = "push_tickets")
public class PushTicketEntity {
    @Id
    @Column(name = "ticket_id", nullable = false)
    private String ticketId;

    @Column(name = "push_token_id", nullable = false)
    private UUID pushTokenId;

    @Column(name = "sent_at", nullable = false, insertable = false, updatable = false)
    private Instant sentAt;

    @Column(name = "claimed_until")
    private Instant claimedUntil;

    protected PushTicketEntity() {
    }
}
