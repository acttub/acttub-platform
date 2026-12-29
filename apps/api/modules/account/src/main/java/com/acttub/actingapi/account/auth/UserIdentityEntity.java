package com.acttub.actingapi.account.auth;

import com.acttub.actingapi.platform.schema.*;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.*;

@Entity
@Table(name = "user_identities")
class UserIdentityEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID userId;

    @Convert(converter = IdentityProvider.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    IdentityProvider provider;

    /** 탈퇴하면 비우고 {@link #uidHash}만 남긴다 (account.withdraw, ADR-029). */
    String providerUid;

    /** 서버 비밀키로 만든 HMAC(provider, provider_uid). 탈퇴한 신원에만 있다. */
    String uidHash;

    /** 로그인 때 authorization code 로 바꿔 온 애플 토큰의 암호문. 탈퇴 때 폐기 API 에 쓴다. */
    String appleTokenEncrypted;

    /** 서버가 코드 교환으로 받은 네이버 refresh token 의 암호문. 탈퇴 때 토큰 폐기(연동 해제)에 쓴다. */
    String naverTokenEncrypted;

    /** 애플 팀 이전(SOMA-1245) 때 보내는 팀이 받아 둔 이전용 ID. 탈퇴하면 비운다. */
    String appleTransferSub;

    /** 이전용 ID 를 받는 팀의 sub 로 바꿔 {@link #providerUid} 를 갈아 끼운 시각. */
    Instant appleTransferredAt;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    /** 로그인할 때 JPQL UPDATE 로 갱신한다({@code PostgresAuthRepository#markIdentityUsed}). 새 행은 DB 기본값. */
    @Column(nullable = false, insertable = false, updatable = false)
    Instant lastUsedAt;

    protected UserIdentityEntity() {
    }

    public UserIdentityEntity(UUID id, UUID userId, IdentityProvider provider, String providerUid) {
        this(id, userId, provider, providerUid, null);
    }

    public UserIdentityEntity(
            UUID id,
            UUID userId,
            IdentityProvider provider,
            String providerUid,
            String providerTokenEncrypted) {
        super(id);
        this.userId = userId;
        this.provider = provider;
        this.providerUid = providerUid;
        // 토큰 칸은 제공자마다 따로다. 토큰이 없는 제공자에 값이 와도 어디에도 넣지 않는다.
        this.appleTokenEncrypted = provider == IdentityProvider.APPLE ? providerTokenEncrypted : null;
        this.naverTokenEncrypted = provider == IdentityProvider.NAVER ? providerTokenEncrypted : null;
    }

}
