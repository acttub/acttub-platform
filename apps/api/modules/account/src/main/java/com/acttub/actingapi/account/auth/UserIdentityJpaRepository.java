package com.acttub.actingapi.account.auth;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.IdentityProvider;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Tuple;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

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
    List<IdentityProvider> providersOf(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserIdentityEntity i set i.lastUsedAt = :now
            where i.provider = :provider and i.providerUid = :providerUid
            """)
    int markUsed(IdentityProvider provider, String providerUid,
            Instant now);

    /** 같은 신원({@code uq_user_identities_provider_uid})이 있으면 0 이다. 토큰 칸은 제공자마다 따로다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into UserIdentityEntity (id, userId, provider, providerUid, appleTokenEncrypted, naverTokenEncrypted)
            values (:id, :userId, :provider, :providerUid, :appleToken, :naverToken)
            on conflict (provider, providerUid) do nothing
            """)
    int link(UUID id, UUID userId, IdentityProvider provider,
            String providerUid, String appleToken,
            String naverToken);

    boolean existsByProviderAndProviderUidAndAppleTokenEncryptedIsNull(IdentityProvider provider, String providerUid);

    boolean existsByProviderAndProviderUidAndNaverTokenEncryptedIsNull(IdentityProvider provider, String providerUid);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserIdentityEntity i set i.appleTokenEncrypted = :token
            where i.provider = :provider and i.providerUid = :providerUid
            """)
    int storeAppleToken(IdentityProvider provider, String providerUid,
            String token);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserIdentityEntity i set i.naverTokenEncrypted = :token
            where i.provider = :provider and i.providerUid = :providerUid
            """)
    int storeNaverToken(IdentityProvider provider, String providerUid,
            String token);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserIdentityEntity i where i.provider = :provider and i.providerUid = :providerUid")
    int remove(IdentityProvider provider, String providerUid);

    /** 옮겨진 게스트의 신원을 지운다. 자기 트랜잭션을 열지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserIdentityEntity i where i.userId = :userId")
    int removeAllOf(UUID userId);

    // ---- 애플 팀 이전(SOMA-1245). 대상은 제공자 ID 가 남은(탈퇴하지 않은) 애플 신원뿐이다. ----

    String WITHOUT_TRANSFER_SUB = """
            from UserIdentityEntity i
            where i.provider = :provider and i.providerUid is not null
              and i.appleTransferSub is null and i.appleTransferredAt is null
            """;

    @Query("select count(i) " + WITHOUT_TRANSFER_SUB)
    long countWithoutTransferSub(IdentityProvider provider);

    @Query("""
            select new com.acttub.actingapi.account.auth.UserIdentityJpaRepository$Target(i.id, i.providerUid)
            """ + WITHOUT_TRANSFER_SUB + "and i.id > :after order by i.id")
    List<Target> withoutTransferSub(IdentityProvider provider, UUID after, Limit limit);

    /** 제공자 ID 가 그 사이 바뀌었거나 이미 받았으면 0 이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserIdentityEntity i set i.appleTransferSub = :transferSub
            where i.id = :id and i.provider = :provider and i.providerUid = :sub
              and i.appleTransferSub is null and i.appleTransferredAt is null
            """)
    int storeTransferSub(UUID id, IdentityProvider provider, String sub,
            String transferSub);

    String AWAITING_NEW_SUB = """
            from UserIdentityEntity i
            where i.provider = :provider and i.providerUid is not null
              and i.appleTransferSub is not null and i.appleTransferredAt is null
            """;

    @Query("select count(i) " + AWAITING_NEW_SUB)
    long countAwaitingNewSub(IdentityProvider provider);

    @Query("""
            select new com.acttub.actingapi.account.auth.UserIdentityJpaRepository$Target(i.id, i.appleTransferSub)
            """ + AWAITING_NEW_SUB + "and i.id > :after order by i.id")
    List<Target> awaitingNewSub(IdentityProvider provider, UUID after, Limit limit);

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
    int applyNewSub(IdentityProvider provider, String transferSub,
            String newSub, Instant now);

    /** 작업 하나의 대상. {@code value} 는 애플에 보낼 값(sub 또는 이전용 ID)이다. */
    record Target(UUID identityId, String value) {
        @Override
        public String toString() {
            return "Target[" + identityId + "]";
        }
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select i.id as id, i.provider as provider, i.providerUid as providerUid,
                   i.appleTokenEncrypted as appleToken, i.naverTokenEncrypted as naverToken
            from UserIdentityEntity i
            where i.userId = :userId and i.providerUid is not null
            """)
    List<Tuple> lockIdentities(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserIdentityEntity i where i.id = :id")
    void eraseGuest(UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserIdentityEntity i
            set i.uidHash = :uidHash, i.providerUid = null, i.appleTokenEncrypted = null,
                i.naverTokenEncrypted = null, i.appleTransferSub = null
            where i.id = :id
            """)
    void retainHash(UUID id, String uidHash);
}
