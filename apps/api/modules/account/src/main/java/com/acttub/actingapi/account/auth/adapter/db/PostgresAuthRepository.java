package com.acttub.actingapi.account.auth.adapter.db;

import static com.acttub.actingapi.platform.time.SeoulTime.SEOUL;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountDeactivation;
import com.acttub.actingapi.account.auth.app.AuthRepository;
import com.acttub.actingapi.account.auth.app.GuestAccounts;
import com.acttub.actingapi.account.auth.app.IdentityAlreadyLinkedError;
import com.acttub.actingapi.account.auth.app.NewAccount;
import com.acttub.actingapi.account.auth.app.PushTokenRevocation;
import com.acttub.actingapi.account.auth.app.SignupConsents;
import com.acttub.actingapi.account.auth.app.SignupUtmRecorder;
import com.acttub.actingapi.account.auth.domain.RefreshToken;
import com.acttub.actingapi.account.auth.schema.RefreshTokenEntity;
import com.acttub.actingapi.account.auth.schema.UserEntity;
import com.acttub.actingapi.account.auth.schema.UserIdentityEntity;
import com.acttub.actingapi.platform.persistence.UniqueViolation;
import com.acttub.actingapi.platform.schema.IdentityProvider;
import com.acttub.actingapi.platform.schema.UserStatus;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.platform.security.AuthenticatedUsers;
import com.acttub.actingapi.platform.web.ApiException;
import jakarta.persistence.EntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사용자를 소유한 쪽이 배관의 포트를 <b>직접</b> 구현한다 — 위임만 하는 어댑터를 끼우지
 * 않는다 (ADR-017).
 *
 * <p>동의 여부는 여기 없다. 동의 문서와 그 이력을 소유한 쪽은 {@code consent} 이고, 게이트가
 * 묻는 것({@code PendingConsentGate})도 로그인 응답에 실리는 목록({@code auth/app/
 * PendingConsentDocuments})도 그쪽이 답한다 (SOMA-397 12단계).
 *
 * <p>자기 표({@code users}·{@code user_identities}·{@code refresh_tokens}·{@code user_active_days})는 Spring Data·JPQL·HQL 로 읽고
 * 쓴다. 인증 확인·토큰 갱신처럼 요청마다 도는 길의 문장 수는 native 때와 같다({@code AuthStoreIT}). native SQL 로 남은 것은 가입의
 * 동의 기록 넣기 하나다(apps/api/CONTRACT.md §5-9).
 */
@Repository
public class PostgresAuthRepository implements AuthRepository, AuthenticatedUsers, GuestAccounts {
    private final UserJpaRepository users;
    private final UserIdentityJpaRepository identities;
    private final RefreshTokenJpaRepository refreshTokens;
    private final EntityManager entityManager;
    private final TransactionTemplate transaction;
    private final SignupConsents signupConsents;
    private final SignupUtmRecorder signupUtms;
    private final AccountDeactivation deactivation;
    private final PushTokenRevocation pushTokens;

    public PostgresAuthRepository(
            UserJpaRepository users,
            UserIdentityJpaRepository identities,
            RefreshTokenJpaRepository refreshTokens,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager,
            SignupConsents signupConsents,
            SignupUtmRecorder signupUtms,
            AccountDeactivation deactivation,
            PushTokenRevocation pushTokens) {
        this.deactivation = deactivation;
        this.pushTokens = pushTokens;
        this.signupConsents = signupConsents;
        this.signupUtms = signupUtms;
        this.users = users;
        this.identities = identities;
        this.refreshTokens = refreshTokens;
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * 요청마다 부르므로 질의는 하나다. 게스트 여부는 신원으로 판정한다 — 신원이 있고 전부
     * {@code guest} 면 게스트다({@code users} 에 컬럼을 늘리지 않는다, account.guest).
     */
    @Override
    public AuthenticatedUser find(UUID id) {
        return users.findAuthenticated(id, IdentityProvider.GUEST).orElse(null);
    }

    @Override
    public AuthenticatedUser createGuest(String guestUid) {
        return transaction.execute(status -> {
            UserEntity user = users.save(new UserEntity(UUID.randomUUID(), null, UserStatus.ACTIVE));
            identities.saveAndFlush(new UserIdentityEntity(
                    UUID.randomUUID(), user.getId(), IdentityProvider.GUEST, guestUid));
            return new AuthenticatedUser(user.getId(), null, UserStatus.ACTIVE, true);
        });
    }

    @Override
    public boolean activeGuest(UUID userId) {
        AuthenticatedUser user = find(userId);
        return user != null && user.guest() && user.status() == UserStatus.ACTIVE;
    }

    /**
     * 옮겨진 게스트를 닫는다. 리프레시 토큰 <b>행은 남긴다</b> — 그 토큰으로 온 갱신에
     * {@code guest_transferred} 를 답하려면 누구의 토큰인지 알아야 한다.
     *
     * <p>트랜잭션을 열지 않는다 — 부르는 쪽(이관)의 것에 참여하고, 없으면 {@code executeUpdate} 가 거절한다.
     */
    @Override
    public void closeTransferredGuest(UUID guestId, Instant now) {
        deactivation.deactivate(guestId, now);
        identities.removeAllOf(guestId);
        refreshTokens.revokeAllActiveByUserId(guestId, now);
    }

    @Override
    public AuthenticatedUser findByEmail(String email) {
        return users.findAuthenticatedByEmail(email)
                .map(PostgresAuthRepository::authenticated)
                .orElse(null);
    }

    @Override
    public AuthenticatedUser findByIdentity(String provider, String uid) {
        return users.findAuthenticatedByIdentity(provider(provider), uid)
                .map(PostgresAuthRepository::authenticated)
                .orElse(null);
    }

    /**
     * 같은 사람이 동시에 두 번 로그인하면 둘째의 UPDATE 는 0행이고, 첫째가 바꾼 sub 로 다시 찾는다. 새 sub 의 신원이 그 사이
     * 따로 생겼으면 유니크 제약에 걸린다 — 덮지 않고 그 신원으로 찾는다.
     */
    @Override
    public AuthenticatedUser adoptTransferredAppleIdentity(String transferSub, String newSub, Instant now) {
        try {
            transaction.executeWithoutResult(status ->
                    identities.applyNewSub(IdentityProvider.APPLE, transferSub, newSub, now));
        } catch (DataIntegrityViolationException race) {
            // 아래 조회가 이미 있는 신원을 찾는다. 다른 제약이면 그대로 던진다.
            if (!UniqueViolation.of(race, PostgresAppleTransferRecords.PROVIDER_UID_UNIQUE)) {
                throw race;
            }
        }
        return findByIdentity(IdentityProvider.APPLE.dbValue(), newSub);
    }

    @Override
    public AuthenticatedUser createAccount(NewAccount account, Instant now) {
        return transaction.execute(status -> {
            UserEntity user = users.save(new UserEntity(
                    UUID.randomUUID(), account.email(), UserStatus.ACTIVE, account.ageConfirmed() ? now : null));
            identities.saveAndFlush(new UserIdentityEntity(
                    UUID.randomUUID(),
                    user.getId(),
                    provider(account.provider()),
                    account.providerUid(),
                    account.providerTokenEncrypted()));
            // 동의 기록은 `consent` 의 테이블이라 그 주인이 넣는다. 계정과 한 트랜잭션이다.
            signupConsents.record(user.getId(), account.consents(), now);
            if (account.utm() != null) {
                // 유입 출처는 `profile` 의 테이블이라 그 주인이 넣는다.
                signupUtms.record(user.getId(), account.utm());
            }
            return authenticated(user);
        });
    }

    @Override
    public List<String> providersOf(UUID userId) {
        return identities.providersOf(userId).stream().map(IdentityProvider::dbValue).toList();
    }

    @Override
    public void markIdentityUsed(String provider, String uid, Instant now) {
        transaction.executeWithoutResult(status -> identities.markUsed(provider(provider), uid, now));
    }

    @Override
    public void updateEmailIfFree(UUID userId, String email) {
        transaction.executeWithoutResult(status -> users.updateEmailIfFree(userId, email));
    }

    @Override
    public void linkIdentity(UUID user, String provider, String uid, String providerTokenEncrypted) {
        IdentityProvider identityProvider = provider(provider);
        transaction.executeWithoutResult(status -> {
            // 탈퇴와 같은 행을 먼저 잡는다. 탈퇴가 먼저 끝났으면 파기한 계정에 신원을 다시 붙이지 않는다.
            if (deactivation.lock(user) != AccountDeactivation.State.ACTIVE) {
                throw new ApiException(403, "account_deactivated");
            }
            // 토큰 칸은 제공자마다 따로다. 이미 있는 신원이면 0 이고, 그 주인을 읽어 판정한다.
            int inserted = identities.link(UUID.randomUUID(), user, identityProvider, uid,
                    identityProvider == IdentityProvider.APPLE ? providerTokenEncrypted : null,
                    identityProvider == IdentityProvider.NAVER ? providerTokenEncrypted : null);
            if (inserted == 1) {
                return;
            }
            UUID owner = identities.findByProviderAndProviderUid(identityProvider, uid)
                    .map(UserIdentityEntity::getUserId)
                    .orElse(null);
            if (!user.equals(owner)) {
                throw new IdentityAlreadyLinkedError(
                        "identity is already linked to another user");
            }
        });
    }

    @Override
    public boolean lacksProviderToken(String provider, String uid) {
        IdentityProvider identityProvider = provider(provider);
        return switch (identityProvider) {
            case APPLE -> identities.existsByProviderAndProviderUidAndAppleTokenEncryptedIsNull(identityProvider, uid);
            case NAVER -> identities.existsByProviderAndProviderUidAndNaverTokenEncryptedIsNull(identityProvider, uid);
            default -> false;
        };
    }

    /** 토큰 암호문을 두는 칸은 제공자마다 따로다. 토큰이 없는 제공자는 아무것도 하지 않는다. */
    @Override
    public void storeProviderToken(String provider, String uid, String providerTokenEncrypted) {
        IdentityProvider identityProvider = provider(provider);
        switch (identityProvider) {
            case APPLE -> transaction.executeWithoutResult(status ->
                    identities.storeAppleToken(identityProvider, uid, providerTokenEncrypted));
            case NAVER -> transaction.executeWithoutResult(status ->
                    identities.storeNaverToken(identityProvider, uid, providerTokenEncrypted));
            default -> {
            }
        }
    }

    @Override
    public void removeIdentity(String provider, String uid) {
        transaction.executeWithoutResult(status -> identities.remove(provider(provider), uid));
    }

    @Override
    public void issueRefresh(
            UUID user,
            String hash,
            Instant expires,
            String device,
            Instant issued) {
        validateHash(hash);
        transaction.executeWithoutResult(status -> {
            refreshTokens.saveAndFlush(
                    new RefreshTokenEntity(
                            UUID.randomUUID(), user, hash, device, issued, expires));
            recordActiveDay(user, issued);
        });
    }

    @Override
    public RefreshToken getRefresh(String hash) {
        validateHash(hash);
        return refreshTokens.findByTokenHash(hash)
                .map(PostgresAuthRepository::refresh)
                .orElse(null);
    }

    /**
     * 판정과 교체가 한 트랜잭션·한 잠금 안에서 난다. 무엇이 바뀐 토큰이고 무엇이 버린 토큰인지는
     * {@link RefreshToken} 이 정하고, 여기서는 {@code FOR UPDATE} 로 잡은 채 그것을 묻는다.
     */
    @Override
    public Rotation rotate(
            String oldHash,
            String newHash,
            Instant expires,
            String device,
            Instant now) {
        validateHash(oldHash);
        validateHash(newHash);
        return transaction.execute(status -> {
            RefreshTokenEntity oldEntity = refreshTokens.findByTokenHashForUpdate(oldHash)
                    .orElse(null);
            if (oldEntity == null) {
                return new Rotation(null, false);
            }
            RefreshToken old = refresh(oldEntity);
            RefreshTokenEntity lost = null;
            if (old.discarded()) {
                return reused(old, now);
            } else if (old.replaced()) {
                lost = refreshTokens.findByIdForUpdate(old.replacedById()).orElse(null);
                if (lost == null || !refresh(lost).untouched(now)) {
                    return reused(old, now);
                }
            } else if (old.revoked() || old.expiredAt(now)) {
                if (!old.revoked()) {
                    oldEntity.revoke(now);
                }
                return new Rotation(null, false);
            }

            UUID replacement = UUID.randomUUID();
            refreshTokens.saveAndFlush(new RefreshTokenEntity(
                    replacement,
                    old.userId(),
                    newHash,
                    device != null ? device : old.deviceInfo(),
                    now,
                    expires));
            if (lost != null) {
                lost.discard(replacement, now);
            }
            oldEntity.replaceWith(replacement, now);
            recordActiveDay(old.userId(), now);
            return new Rotation(replacement, false);
        });
    }

    /**
     * 두 곳이 같은 세션을 쥐고 있다. 누가 주인인지 알 수 없어 그 계정의 살아 있는 토큰을 전부 끊고 푸시 토큰도 지운다.
     * 그 세션이 이미 끝났으면 거절만 한다. 남은 것은 그 뒤에 새로 한 로그인이거나 다른 기기의 세션이다.
     */
    private Rotation reused(RefreshToken token, Instant now) {
        if (!sessionAlive(token, now)) {
            return new Rotation(null, false);
        }
        revokeEverySession(token.userId(), now);
        return new Rotation(null, true);
    }

    /**
     * 겹친 갱신이 아직 커밋하지 않았으면 끊는 문장은 그 토큰 행에서 기다렸다가, 그 갱신이 넣은 새 토큰은 보지 못하고 끝난다. 그래서 살아
     * 있는 것이 없을 때까지 다시 끊는다.
     */
    private void revokeEverySession(UUID user, Instant now) {
        do {
            refreshTokens.revokeAllActiveByUserId(user, now);
        } while (refreshTokens.existsByUserIdAndRevokedAtIsNull(user));
        pushTokens.revokeAllOf(user);
    }

    /**
     * 이 토큰에서 이어진 마지막 토큰이 살아 있는가. 너무 멀어 마지막을 찾지 못하면 살아 있다고 본다 — 훔친 쪽이 갱신을 거듭해 주인의
     * 토큰을 따돌리지 못하게. 잠그지 않고 읽는다 — 회원의 토큰을 모두 끊기 전에 살아 있는 행을 쥐면, 같은 회원의 다른 세션에서 함께
     * 끊는 쪽과 서로 기다린다.
     */
    private boolean sessionAlive(RefreshToken token, Instant now) {
        return refreshTokens.findLastOfSession(token.id())
                .flatMap(refreshTokens::findById)
                .map(last -> refresh(last).untouched(now))
                .orElse(true);
    }

    /**
     * 토큰을 받거나 갱신한 날(KST)을 접속일로 남긴다(V41, ops 리텐션의 원장). 하루 한 줄이라 두 번째부터는
     * 아무것도 하지 않는다. 탈퇴한 계정에는 쓰지 않는다 — 탈퇴는 토큰을 폐기한 **뒤에** 이 행을 지우므로
     * ({@code PostgresAccountClosure#withdraw}) 같은 토큰을 잡은 갱신과 순서가 정해진다.
     * {@code users} 행은 잠그지 않는다: 갱신은 토큰 행을 먼저 잡고 탈퇴는 {@code users} 행을 먼저 잡으므로
     * 여기서 {@code users} 를 잠그면 둘이 서로를 기다릴 수 있다.
     */
    private void recordActiveDay(UUID user, Instant at) {
        users.recordActiveDay(user, LocalDate.ofInstant(at, SEOUL));
    }

    @Override
    public boolean revoke(String hash, Instant now) {
        validateHash(hash);
        return Boolean.TRUE.equals(transaction.execute(status ->
                refreshTokens.revokeActiveByTokenHash(hash, now) > 0 || revokeSuccessor(hash, now)));
    }

    /**
     * 이미 새 토큰에 자리를 넘긴 토큰이면 그 세션의 마지막 토큰을 폐기한다. 모두 같은 기기의 세션이다. 마지막을 찾고 잠그는 사이에
     * 겹친 갱신이 끝났으면 잠근 행에 다음 토큰이 적혀 있으므로 거기서 다시 찾는다. 너무 멀어 찾지 못하면 그 회원의 토큰을 모두 끊는다.
     */
    private boolean revokeSuccessor(String hash, Instant now) {
        RefreshTokenEntity token = refreshTokens.findByTokenHash(hash).orElse(null);
        if (token == null) {
            return false;
        }
        do {
            UUID user = token.getUserId();
            token = refreshTokens.findLastOfSession(token.getId()).flatMap(refreshTokens::findByIdForUpdate).orElse(null);
            if (token == null) {
                revokeEverySession(user, now);
                return true;
            }
        } while (token.getReplacedById() != null);
        if (token.getRevokedAt() != null) {
            return false;
        }
        token.revoke(now);
        return true;
    }

    private static AuthenticatedUser authenticated(UserEntity entity) {
        return new AuthenticatedUser(
                entity.getId(), entity.getEmail(), entity.getStatus());
    }

    private static AuthenticatedUser authenticated(
            UserJpaRepository.AuthenticatedUserProjection projection) {
        return new AuthenticatedUser(
                projection.getId(), projection.getEmail(), projection.getStatus());
    }

    private static RefreshToken refresh(RefreshTokenEntity entity) {
        return new RefreshToken(
                entity.getId(),
                entity.getUserId(),
                entity.getReplacedById(),
                entity.getExpiresAt(),
                entity.getRevokedAt(),
                entity.getDiscardedAt(),
                entity.getDeviceInfo());
    }

    private static IdentityProvider provider(String raw) {
        return IdentityProvider.valueOf(raw.toUpperCase(Locale.ROOT));
    }

    private static void validateHash(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("expected SHA-256 hex");
        }
    }
}
