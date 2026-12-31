package com.acttub.actingapi.community.challenge;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 참여작 재생 사건 하나(조회수 1). 키는 클라이언트가 만든 사건 id 라, 같은 사건의 재전송은 한 번만 반영된다. 7일 뒤 지운다.
 * 저장소는 HQL insert·delete 로만 쓴다.
 */
@Entity
@Table(name = "entry_view_events")
class EntryViewEventEntity {
    @Id
    @Column(nullable = false)
    public UUID eventId;
    @Column(nullable = false)
    public UUID entryId;
    @Column(nullable = false)
    public UUID userId;
    @Column(nullable = false)
    public Instant createdAt;

    protected EntryViewEventEntity() { }
}
