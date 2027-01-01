package com.acttub.actingapi.account.auth;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.UserStatus;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.platform.security.TransferredGuests;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.stereotype.Service;

/**
 * 로그인한 뒤의 토큰 — 발급, 갱신, 로그아웃. 누구에게 줄지는 {@link AuthService} 가 정한다.
 *
 * <p>레이트리밋은 여기 없다 — 요청을 받는 자리에 남는다.
 */
@Service
class SessionTokens {
    private final PostgresAuthRepository accounts;
    private final TransferredGuests transferred;
    private final JwtService jwt;
    private final Clock clock;

    SessionTokens(PostgresAuthRepository accounts, TransferredGuests transferred, JwtService jwt, Clock clock) {
        this.accounts = accounts;
        this.transferred = transferred;
        this.jwt = jwt;
        this.clock = clock;
    }

    /** 액세스·refresh 한 쌍을 발급하고 refresh 를 저장한다. */
    public TokenPair issue(UUID userId, String device) {
        var access = jwt.issueAccessToken(userId);
        var refresh = jwt.issueRefreshToken(userId);
        accounts.issueRefresh(
                userId,
                JwtService.hashToken(refresh.value()),
                refresh.expiresAt(),
                device,
                clock.instant());
        return new TokenPair(access.value(), refresh.value(), JwtService.ACCESS_TTL_SECONDS);
    }

    /**
     * refresh 토큰을 확인하고 그것을 낸 사람을 찾는다.
     *
     * <p>어긋난 것은 이유를 가리지 않고 전부 401 {@code invalid_refresh_token} 이다 — 어느
     * 단계에서 걸렸는지 알려주면 토큰을 가진 쪽이 그것을 단서로 쓴다.
     *
     * <p>📌 <b>잡은 시각을 함께 돌려준다.</b> 갱신 한 번은 확인부터 회전까지 <b>같은 시각</b>을
     * 써야 한다 — 두 단계가 각자 시계를 보면 그 사이에 초 경계를 넘었을 때 검증에 쓴 시각과
     * 발급된 토큰의 {@code iat} 가 갈린다. 그 사이에 레이트리밋이 끼어 있어(요청의 주체로 세는
     * 일이라 web 의 몫이다) 한 메서드로 합칠 수 없으므로, 시각을 밖으로 내보낸다.
     */
    public RefreshAttempt begin(String refreshToken) {
        Instant now = clock.instant();
        JwtService.TokenClaims claims;
        try {
            claims = jwt.decode(refreshToken, "refresh", now);
        } catch (JwtService.TokenValidationException invalid) {
            throw invalidRefresh(invalid);
        }
        RefreshToken stored = accounts.getRefresh(JwtService.hashToken(refreshToken));
        if (stored == null || !stored.userId().equals(claims.userId())) {
            throw invalidRefresh();
        }
        AuthenticatedUser user = accounts.find(claims.userId());
        if (user == null) {
            throw invalidRefresh();
        }
        // 옮겨진 게스트의 사유가 먼저다. 웹은 이 401 의 사유를 보고 "옮겼어요" 안내를 띄운다 — 사유가
        // 없으면 안내 없이 새 게스트로 이어 간다.
        refuseIf(user.status() == UserStatus.DEACTIVATED && transferred.transferredGuest(user.id()),
                401, "guest_transferred");
        user.requireUsable();
        return new RefreshAttempt(user, now);
    }

    /** 위 {@link #begin} 로 주체를 확인한 뒤, 그것이 준 시각으로 부른다. */
    public TokenPair rotate(
            UUID userId,
            String oldRefreshToken,
            String device,
            Instant now) {
        var access = jwt.issue(userId, "access", JwtService.ACCESS_TTL_SECONDS, now);
        var replacement = jwt.issue(userId, "refresh", JwtService.REFRESH_TTL_SECONDS, now);
        PostgresAuthRepository.Rotation rotation = accounts.rotate(
                JwtService.hashToken(oldRefreshToken),
                JwtService.hashToken(replacement.value()),
                replacement.expiresAt(),
                device,
                now);
        if (rotation.reused() || rotation.id() == null) {
            throw invalidRefresh();
        }
        return new TokenPair(access.value(), replacement.value(), JwtService.ACCESS_TTL_SECONDS);
    }

    /**
     * 로그아웃 — 요청에 실린 리프레시 토큰의 세션 <b>하나만</b> 끝낸다. 그 토큰이 이미 새 토큰으로 바뀌었으면 지금 살아
     * 있는 새 토큰을 폐기한다. 다른 기기의 세션은 그대로다.
     *
     * <p><b>멱등이다.</b> 이미 폐기됐거나 모르는 토큰, 위조된 토큰, 그리고 <b>남의 토큰</b>이어도 같은
     * 결과(204)이고 아무것도 폐기하지 않는다. 주체와 토큰의 소유자를 둘 다 보는 것은 그대로다 — 남의
     * 세션을 끊을 수 없고, 그 토큰이 실재하는지도 알려 주지 않는다.
     */
    public void revoke(UUID userId, String refreshToken) {
        JwtService.TokenClaims claims;
        try {
            claims = jwt.decodeRefreshToken(refreshToken);
        } catch (JwtService.TokenValidationException unusable) {
            return;
        }
        String hash = JwtService.hashToken(refreshToken);
        RefreshToken stored = accounts.getRefresh(hash);
        if (claims.userId().equals(userId) && stored != null && stored.userId().equals(userId)) {
            accounts.revoke(hash, clock.instant());
        }
    }

    private static ApiException invalidRefresh() {
        return invalidRefresh(null);
    }

    private static ApiException invalidRefresh(Throwable cause) {
        return new ApiException(401, "invalid_refresh_token", cause);
    }

    /** 발급한 토큰 한 쌍을 {@link AuthController}가 응답에 담는다. */
    public record TokenPair(String accessToken, String refreshToken, long expiresIn) {
    }

    /** 갱신을 낸 사람과, 그 갱신 한 번이 쓸 시각. */
    public record RefreshAttempt(AuthenticatedUser user, Instant now) {
    }
}
