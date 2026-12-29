package com.acttub.actingapi.account.auth.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * 저장돼 있는 refresh 토큰 하나. docs/ARCHITECTURE.md 가 말하는 Domain Model 이며
 * {@code refresh_tokens} 행을 옮겨 담는다.
 *
 * <p>회전의 판정이 여기 산다. 판정을 <b>부르는 자리</b>는 저장소의 트랜잭션 안이다 —
 * {@code FOR UPDATE} 로 행을 잡은 채 갈라야 두 요청이 같은 토큰을 함께 회전시키지 못한다.
 * 그 경계는 SQL 이 지키고, 무엇을 어떻게 부를지는 여기가 정한다.
 */
public record RefreshToken(
        UUID id,
        UUID userId,
        UUID replacedById,
        Instant expiresAt,
        Instant revokedAt,
        Instant discardedAt,
        String deviceInfo) {

    /**
     * 이미 새 토큰에 자리를 넘긴 토큰인가. {@link #discarded 버린 토큰}도 대신 준 토큰을 가리키므로 버렸는지를 먼저 본다.
     *
     * <p>다시 왔다고 바로 도난은 아니다. 서버가 새 토큰으로 바꾼 뒤 응답이 끊기면 앱은 새 토큰을 모른 채 옛 토큰을 다시
     * 보낸다. 그래서 다음 토큰이 {@link #untouched 아직 한 번도 안 쓰였으면} 그것을 버리고 새로 준다.
     */
    public boolean replaced() {
        return replacedById != null;
    }

    /**
     * 앱이 받지 못했다고 보고 버린 토큰인가. 버린 토큰이 나타났다는 것은 받지 못한 줄 알았던 토큰을 누군가 쥐고 있다는
     * 뜻이다 — 두 곳이 같은 세션을 쥐고 있으므로, 그 세션이 살아 있으면 그 계정의 살아 있는 토큰을 전부 끊는다.
     */
    public boolean discarded() {
        return discardedAt != null;
    }

    /** 살아 있고 한 번도 갱신에 쓰이지 않았는가. 쓰인 토큰은 새 토큰에 자리를 넘기면서 폐기된다. */
    public boolean untouched(Instant now) {
        return !revoked() && !expiredAt(now);
    }

    public boolean revoked() {
        return revokedAt != null;
    }

    /** 경계는 배타다 — 만료 시각과 정확히 같은 순간은 이미 못 쓴다. */
    public boolean expiredAt(Instant now) {
        return !expiresAt.isAfter(now);
    }
}
