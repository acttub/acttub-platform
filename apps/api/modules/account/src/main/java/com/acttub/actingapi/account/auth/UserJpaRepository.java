package com.acttub.actingapi.account.auth;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.IdentityProvider;
import com.acttub.actingapi.platform.schema.UserStatus;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface UserJpaRepository extends JpaRepository<UserEntity, UUID>, AccountFacts, MemoryEpoch, DeletedPracticeAccount {

    @Override
    @Query("select u.createdAt from UserEntity u where u.id = :userId")
    Optional<Instant> signedUpAt(UUID userId);

    @Override
    @Query("select u.email from UserEntity u where u.id = :userId and u.email is not null")
    Optional<String> email(UUID userId);

    @Override
    @Query("select count(u) > 0 from UserEntity u where u.id = :userId and u.status = ACTIVE")
    boolean active(UUID userId);

    @Override
    @Query("""
            select count(u) > 0 from UserEntity u
            where u.id = :userId and u.status = ACTIVE
              and exists (select 1 from UserIdentityEntity i where i.userId = u.id and i.provider <> GUEST)
            """)
    boolean activeMember(UUID userId);

    /** 로그인에서 찾는 두 경로는 게스트 여부를 판정하지 않는다. */
    @Query("""
            select new com.acttub.actingapi.platform.security.AuthenticatedUser(u.id, u.email, u.status)
            from UserEntity u where u.email = :email
            """)
    AuthenticatedUser findAuthenticatedByEmail(String email);

    @Query("""
            select new com.acttub.actingapi.platform.security.AuthenticatedUser(u.id, u.email, u.status)
            from UserEntity u, UserIdentityEntity i
            where i.userId = u.id and i.provider = :provider and i.providerUid = :providerUid
            """)
    AuthenticatedUser findAuthenticatedByIdentity(IdentityProvider provider, String providerUid);

    /**
     * 요청마다 부르는 인증 확인 — 한 문장이다. 게스트 여부는 신원으로 판정한다: 신원이 있고 전부 {@code guest} 면 게스트다
     * ({@code users} 에 컬럼을 늘리지 않는다, account.guest).
     */
    @Query("""
            select new com.acttub.actingapi.platform.security.AuthenticatedUser(u.id, u.email, u.status,
                case when exists (select 1 from UserIdentityEntity i where i.userId = u.id)
                          and not exists (select 1 from UserIdentityEntity g where g.userId = u.id and g.provider <> :guest)
                     then true else false end)
            from UserEntity u
            where u.id = :id
            """)
    AuthenticatedUser findAuthenticated(UUID id, IdentityProvider guest);

    /** 아무도(자기 자신도) 쓰지 않는 이메일일 때만 바꾼다. 겹친 탈퇴가 먼저 끝났으면 지운 이메일을 다시 채우지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserEntity u set u.email = :email, u.updatedAt = instant
            where u.id = :id and u.deactivatedAt is null
              and not exists (select 1 from UserEntity taken where taken.email = :email)
            """)
    int updateEmailIfFree(UUID id, String email);

    /**
     * 그날(KST)의 접속일. 하루 한 줄이라 두 번째부터는 아무것도 하지 않는다. 탈퇴한 계정에는 쓰지 않는다. 앞선 변경을 먼저
     * 내보내 문장 순서를 지킨다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into UserActiveDayEntity (userId, day)
            select u.id, :day from UserEntity u where u.id = :id and u.deactivatedAt is null
            on conflict do nothing
            """)
    int recordActiveDay(UUID id, LocalDate day);

    @Query("select count(u) > 0 from UserEntity u where u.id = :userId and u.ageConfirmedAt is not null")
    boolean confirmed(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserEntity u set u.ageConfirmedAt = :now, u.updatedAt = :now
            where u.id = :userId and u.ageConfirmedAt is null
            """)
    void confirm(UUID userId, Instant now);

    @Override
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update UserEntity u set u.memoryEpoch = u.memoryEpoch + 1, u.updatedAt = instant where u.id = :userId")
    void bump(UUID userId);

    /** 지운 연습을 들고 있는 계정은 로그인 신원이 없다. 연습 삭제가 연 트랜잭션에서만 만든다. */
    UUID DELETED_PRACTICE_ACCOUNT = UUID.fromString("00000000-0000-4000-8000-00000000de1e");

    @Override
    default UUID ensure(Instant now) {
        createIfAbsent(DELETED_PRACTICE_ACCOUNT, UserStatus.DEACTIVATED, now);
        return DELETED_PRACTICE_ACCOUNT;
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into UserEntity (id, status, createdAt, updatedAt, retentionPurgedAt)
            values (:id, :deactivated, :now, :now, :now)
            on conflict (id) do nothing
            """)
    void createIfAbsent(UUID id, UserStatus deactivated, Instant now);

    /**
     * ⚠ 새 코드가 {@code users.nickname} 을 건드리는 곳은 이 한 문장뿐이다 (SOMA-528 결정 I-3). V9 는 옛 닉네임을
     * {@code user_profiles.name} 으로 복사만 해서 값이 이 컬럼에도 남아 있고, 탈퇴는 이름을 지체 없이 파기해야 한다. 컬럼을
     * 지우려면 먼저 이 쓰기를 걷어낸 릴리스를 내고(N+1), 그다음 릴리스에서 DROP COLUMN 한다(N+2) — 삭제와 그것을 안 쓰는 코드를
     * 한 릴리스에 묶지 않는다(docs/BRANCHING-STRATEGY.md 「DB와 배포 안전성」).
     *
     * <p>{@code nickname} 은 {@code UserEntity} 에 매핑하지 않아 native 로 둔다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE users SET email=NULL,nickname=NULL WHERE id=:userId", nativeQuery = true)
    void eraseEmail(UUID userId);
}
