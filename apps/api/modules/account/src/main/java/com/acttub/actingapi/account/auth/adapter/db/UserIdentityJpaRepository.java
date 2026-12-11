package com.acttub.actingapi.account.auth.adapter.db;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.account.auth.schema.UserIdentityEntity;
import com.acttub.actingapi.platform.schema.IdentityProvider;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface UserIdentityJpaRepository extends JpaRepository<UserIdentityEntity, UUID> {

    Optional<UserIdentityEntity> findByProviderAndProviderUid(
            IdentityProvider provider,
            String providerUid);

    /** uid 가 있는 신원의 제공자를 마지막 사용이 늦은 것부터(같으면 이름순) 하나씩. */
    @Query("""
            select i.provider from UserIdentityEntity i
            where i.userId = :userId and i.providerUid is not null
            group by i.provider
            order by max(i.lastUsedAt) desc, i.provider
            """)
    List<IdentityProvider> providersOf(@Param("userId") UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserIdentityEntity i set i.lastUsedAt = :now
            where i.provider = :provider and i.providerUid = :providerUid
            """)
    int markUsed(@Param("provider") IdentityProvider provider, @Param("providerUid") String providerUid,
            @Param("now") Instant now);

    /** 같은 신원({@code uq_user_identities_provider_uid})이 있으면 0 이다. 토큰 칸은 제공자마다 따로다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into UserIdentityEntity (id, userId, provider, providerUid, appleTokenEncrypted, naverTokenEncrypted)
            values (:id, :userId, :provider, :providerUid, :appleToken, :naverToken)
            on conflict (provider, providerUid) do nothing
            """)
    int link(@Param("id") UUID id, @Param("userId") UUID userId, @Param("provider") IdentityProvider provider,
            @Param("providerUid") String providerUid, @Param("appleToken") String appleToken,
            @Param("naverToken") String naverToken);

    boolean existsByProviderAndProviderUidAndAppleTokenEncryptedIsNull(IdentityProvider provider, String providerUid);

    boolean existsByProviderAndProviderUidAndNaverTokenEncryptedIsNull(IdentityProvider provider, String providerUid);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserIdentityEntity i set i.appleTokenEncrypted = :token
            where i.provider = :provider and i.providerUid = :providerUid
            """)
    int storeAppleToken(@Param("provider") IdentityProvider provider, @Param("providerUid") String providerUid,
            @Param("token") String token);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserIdentityEntity i set i.naverTokenEncrypted = :token
            where i.provider = :provider and i.providerUid = :providerUid
            """)
    int storeNaverToken(@Param("provider") IdentityProvider provider, @Param("providerUid") String providerUid,
            @Param("token") String token);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserIdentityEntity i where i.provider = :provider and i.providerUid = :providerUid")
    int remove(@Param("provider") IdentityProvider provider, @Param("providerUid") String providerUid);

    /** 옮겨진 게스트의 신원을 지운다. 자기 트랜잭션을 열지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserIdentityEntity i where i.userId = :userId")
    int removeAllOf(@Param("userId") UUID userId);

    // ---- 애플 팀 이전(SOMA-1245). 대상은 제공자 ID 가 남은(탈퇴하지 않은) 애플 신원뿐이다. ----

    @Query("""
            select count(i) from UserIdentityEntity i
            where i.provider = :provider and i.providerUid is not null
              and i.appleTransferSub is null and i.appleTransferredAt is null
            """)
    long countWithoutTransferSub(@Param("provider") IdentityProvider provider);

    @Query("""
            select i.id as identityId, i.providerUid as payload from UserIdentityEntity i
            where i.provider = :provider and i.providerUid is not null
              and i.appleTransferSub is null and i.appleTransferredAt is null
              and i.id > :after
            order by i.id
            """)
    List<TransferTarget> withoutTransferSub(@Param("provider") IdentityProvider provider, @Param("after") UUID after,
            Limit limit);

    /** 제공자 ID 가 그 사이 바뀌었거나 이미 받았으면 0 이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserIdentityEntity i set i.appleTransferSub = :transferSub
            where i.id = :id and i.provider = :provider and i.providerUid = :sub
              and i.appleTransferSub is null and i.appleTransferredAt is null
            """)
    int storeTransferSub(@Param("id") UUID id, @Param("provider") IdentityProvider provider, @Param("sub") String sub,
            @Param("transferSub") String transferSub);

    @Query("""
            select count(i) from UserIdentityEntity i
            where i.provider = :provider and i.providerUid is not null
              and i.appleTransferSub is not null and i.appleTransferredAt is null
            """)
    long countAwaitingNewSub(@Param("provider") IdentityProvider provider);

    @Query("""
            select i.id as identityId, i.appleTransferSub as payload from UserIdentityEntity i
            where i.provider = :provider and i.providerUid is not null
              and i.appleTransferSub is not null and i.appleTransferredAt is null
              and i.id > :after
            order by i.id
            """)
    List<TransferTarget> awaitingNewSub(@Param("provider") IdentityProvider provider, @Param("after") UUID after,
            Limit limit);

    /** 그 제공자 ID 가 다른 신원 행에 이미 붙어 있는가. */
    boolean existsByProviderAndProviderUidAndIdNot(IdentityProvider provider, String providerUid, UUID id);

    /**
     * 이전용 ID(값이 있으면 유일하다)로 찾은 아직 옮기지 않은 신원의 제공자 ID 를 받는 팀의 sub 로 바꾼다. 교환 작업과
     * 로그인이 같이 쓴다. 이미 바뀌었거나 탈퇴했으면 0 이다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserIdentityEntity i set i.providerUid = :newSub, i.appleTransferredAt = :now
            where i.provider = :provider and i.appleTransferSub = :transferSub
              and i.providerUid is not null and i.appleTransferredAt is null
            """)
    int applyNewSub(@Param("provider") IdentityProvider provider, @Param("transferSub") String transferSub,
            @Param("newSub") String newSub, @Param("now") Instant now);

    interface TransferTarget {
        UUID getIdentityId();

        /** 애플에 보낼 값 — sub 또는 이전용 ID. */
        String getPayload();
    }
}
