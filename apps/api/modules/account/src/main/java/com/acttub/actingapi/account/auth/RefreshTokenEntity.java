package com.acttub.actingapi.account.auth;

import com.acttub.actingapi.platform.schema.*;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.*;
import jakarta.validation.constraints.Pattern;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "refresh_tokens")
class RefreshTokenEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID userId;

    public UUID replacedById;

    // bpchar 이라 JdbcTypeCode 를 함께 준다. columnDefinition 만으로는 Hibernate 가 String 을
    // VARCHAR 로 보고 ddl-auto: validate 가 CHAR 컬럼과 불일치로 죽는다 (docs/archive/soma287/M2-foundation.md B).
    @Pattern(regexp = "[0-9a-f]{64}")
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, columnDefinition = "char(64)")
    public String tokenHash;

    public String deviceInfo;

    @Column(nullable = false, updatable = false)
    Instant issuedAt;

    @Column(nullable = false)
    public Instant expiresAt;

    public Instant revokedAt;

    public Instant discardedAt;

    protected RefreshTokenEntity() {
    }

    public RefreshTokenEntity(
            UUID id,
            UUID userId,
            String tokenHash,
            String deviceInfo,
            Instant issuedAt,
            Instant expiresAt) {
        super(id);
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.deviceInfo = deviceInfo;
        this.issuedAt = issuedAt;
        this.expiresAt = expiresAt;
    }

    public void replaceWith(UUID replacement, Instant now) {
        replacedById = replacement;
        revokedAt = now;
    }

    public void revoke(Instant now) {
        revokedAt = now;
    }

    /** 앱이 받지 못했다고 보고 버린다. 대신 준 토큰에 이어 두어, 뒤에 이 토큰이 나타나도 같은 세션을 찾아간다. */
    public void discard(UUID replacement, Instant now) {
        discardedAt = now;
        replaceWith(replacement, now);
    }
}
