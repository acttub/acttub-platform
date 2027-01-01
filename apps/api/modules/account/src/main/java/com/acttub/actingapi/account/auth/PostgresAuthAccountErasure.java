package com.acttub.actingapi.account.auth;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.IdentityProvider;
import com.acttub.actingapi.platform.security.AccountSecrets;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;

/**
 * 계정을 닫을 때 {@code auth} 의 표에서 하는 일: 신원, 이메일, 리프레시 토큰, 접속일 (account.withdraw, ADR-029).
 *
 * <p>트랜잭션을 열지 않는다 — 계정을 닫는 트랜잭션에 참여한다.
 */
@Repository
class PostgresAuthAccountErasure implements AccountErasure {

    private final UserJpaRepository users;
    private final UserIdentityJpaRepository identities;
    private final RefreshTokenJpaRepository tokens;
    private final PostgresAccountHousekeeping housekeeping;
    private final AccountSecrets secrets;
    private final ProviderDisconnectCleanup cleanups;

    PostgresAuthAccountErasure(
            UserJpaRepository users,
            UserIdentityJpaRepository identities,
            RefreshTokenJpaRepository tokens,
            PostgresAccountHousekeeping housekeeping,
            AccountSecrets secrets,
            ProviderDisconnectCleanup cleanups) {
        this.users = users;
        this.identities = identities;
        this.tokens = tokens;
        this.housekeeping = housekeeping;
        this.secrets = secrets;
        this.cleanups = cleanups;
    }

    @Override
    public Set<AccountErasureStep> steps() {
        return EnumSet.of(AccountErasureStep.IDENTITIES, AccountErasureStep.EMAIL, AccountErasureStep.SESSIONS);
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        return switch (step) {
            case IDENTITIES -> hashIdentities(account);
            case EMAIL -> {
                users.eraseEmail(account.userId());
                yield List.of();
            }
            case SESSIONS -> {
                endSessions(account);
                yield List.of();
            }
            default -> throw new IllegalArgumentException("not an auth step: " + step);
        };
    }

    /**
     * 신원마다 해시만 남기고 제공자 ID 와 토큰을 비운다. 그 전에 서버가 해제해야 하는 제공자의 값을 장부로 옮긴다 — 애플은
     * 토큰으로 폐기하고, 카카오는 회원번호로 끊고, 네이버는 refresh token 을 폐기한다. 구글은 앱이 탈퇴 요청 직전에 SDK 로 끊는다.
     *
     * <p>이미 해시로 바뀐 신원(다시 온 탈퇴 요청)은 건드리지 않는다. 게스트 신원은 해시를 남기지 않고 지운다.
     */
    private List<UUID> hashIdentities(ClosingAccount account) {
        List<UUID> scheduled = new ArrayList<>();
        for (Tuple identity : identities.lockIdentities(account.userId())) {
            UUID id = identity.get("id", UUID.class);
            IdentityProvider provider = identity.get("provider", IdentityProvider.class);
            String providerUid = identity.get("providerUid", String.class);
            // 게스트 신원은 해시 없이 행째 지운다(account.guest). 서버가 만든 난수라 다시 올 사람이 없고,
            // 해시의 쓰임인 보관 동의 철회도 게스트에게는 없다(선택 문서를 묻지 않는다).
            if (provider == IdentityProvider.GUEST) {
                identities.eraseGuest(id);
                continue;
            }
            String appleToken = identity.get("appleToken", String.class);
            String naverToken = identity.get("naverToken", String.class);
            // 토큰은 이미 암호문이라 그대로 옮긴다. 카카오 회원번호는 평문이었으므로 여기서 암호화한다.
            if (provider == IdentityProvider.APPLE && appleToken != null) {
                scheduled.add(cleanups.enqueue(account.userId(), "apple_revoke", appleToken, account.now()));
            } else if (provider == IdentityProvider.NAVER && naverToken != null) {
                scheduled.add(cleanups.enqueue(account.userId(), "naver_revoke", naverToken, account.now()));
            } else if (provider == IdentityProvider.KAKAO) {
                scheduled.add(cleanups.enqueue(account.userId(), "kakao_unlink", secrets.encrypt(providerUid), account.now()));
            }
            identities.retainHash(id, secrets.identityHash(provider.dbValue(), providerUid));
        }
        return scheduled;
    }

    /**
     * 리프레시 토큰을 폐기하고 접속일(V41)을 지운다. 접속일은 사람과 끊어 남기지 않는다 — 처리방침의 「탈퇴 후 남기는 것」에 없다.
     *
     * <p>⚠ 토큰을 폐기한 <b>뒤에</b> 접속일을 지운다. 같은 토큰을 잡고 있던 갱신은 폐기가 기다린 뒤 커밋되므로, 지우는 문장이 그
     * 갱신이 남긴 줄까지 본다.
     */
    private void endSessions(ClosingAccount account) {
        tokens.revokeAllActiveByUserId(account.userId(), account.now());
        housekeeping.discard(account.userId());
    }
}
