package com.acttub.actingapi.notification.push;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.account.auth.PushTokenRevocation;
import com.acttub.actingapi.platform.text.DottedVersion;
import com.acttub.actingapi.platform.web.OutputLanguage;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PostgresPushTokenRepository implements PushTokenRepository, PushTokenRevocation {
    /** 한 회원의 토큰 수. 앱을 다시 깔 때마다 하나씩 늘고, 알림 한 건이 토큰 수만큼 나간다. */
    static final int MAX_TOKENS_PER_USER = 20;

    private final PushTokenJpaRepository tokens;
    private final AccountRowLock accountRows;

    PostgresPushTokenRepository(
            PushTokenJpaRepository tokens,
            AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.tokens = tokens;
    }

    /** 토글 끄기·탈퇴와 같은 users 행을 먼저 잠근다. 토큰 저장과 기기 수 제한은 같은 트랜잭션이다. */
    @Override
    @Transactional
    public void register(UUID userId, String token, String platform, String appVersion) {
        if (accountRows.lockActive(userId)) {
            tokens.register(userId, token, platform, OutputLanguage.current().getLanguage(), appVersion);
            tokens.deleteAllButLatest(userId, MAX_TOKENS_PER_USER);
        }
    }

    @Override
    @Transactional
    public void unregister(String token) {
        tokens.deleteByToken(token);
    }

    @Override
    public void revokeAllOf(UUID userId) {
        tokens.deleteForUser(userId);
    }

    @Override
    public List<PushTarget> analysisDoneTargets(UUID sessionId) {
        return List.copyOf(tokens.analysisDoneTargets(sessionId));
    }

    @Override
    public List<PushTarget> pronunciationReportTargets(UUID userId, String minAppVersion) {
        return tokens.optedIn(userId).stream()
                .filter(device -> DottedVersion.compare(device.appVersion(), minAppVersion).orElse(-1) >= 0)
                .map(PushTokenJpaRepository.Device::target)
                .toList();
    }

    @Override
    public List<PushTarget> inviteRewardTargets(UUID userId) {
        return tokens.optedIn(userId).stream().map(PushTokenJpaRepository.Device::target).toList();
    }

    @Override
    public List<PushTarget> directMessageTargets(UUID userId) {
        return tokens.directMessageTargets(userId);
    }
}
