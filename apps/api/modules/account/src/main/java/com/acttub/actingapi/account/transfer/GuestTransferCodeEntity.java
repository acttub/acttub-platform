package com.acttub.actingapi.account.transfer;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code guest_transfer_codes} — 웹 게스트의 자료를 앱 회원에게 옮기는 여섯 자리 코드 (ADR-028).
 *
 * <p>코드는 해시로만 저장한다. {@code user_id} 는 코드를 받은 <b>게스트</b>다. 10분·1회용이고
 * 새로 받으면 이전 코드는 무효다 — 그 규칙은 DB 가 아니라 애플리케이션이 지킨다.
 */
@Entity
@Table(name = "guest_transfer_codes")
class GuestTransferCodeEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID userId;

    @Column(nullable = false)
    public String codeHash;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false)
    public Instant expiresAt;

    public Instant usedAt;

    protected GuestTransferCodeEntity() {
    }

    public GuestTransferCodeEntity(UUID id, UUID userId, String codeHash, Instant expiresAt) {
        super(id);
        this.userId = userId;
        this.codeHash = codeHash;
        this.expiresAt = expiresAt;
    }

}
