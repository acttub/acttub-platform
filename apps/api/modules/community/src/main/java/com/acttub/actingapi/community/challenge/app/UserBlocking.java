package com.acttub.actingapi.community.challenge.app;

import java.time.Instant;
import java.util.UUID;

/**
 * 사람 차단을 걸고 푼다 (challenge.block). 차단은 챌린지·게시판·1:1 메시지가 함께 쓰는 한 목록({@code user_blocks})이고 그
 * 테이블은 {@code challenge} 의 것이라, 챌린지와 게시판은 이 Port 하나로 차단을 넣는다(ADR-040).
 *
 * <p>자기 자신인지는 부르는 쪽이 먼저 본다 — 입구마다 답이 다르다(챌린지 422 {@code self_block}, 게시판 400
 * {@code cannot_block_self}).
 */
public interface UserBlocking {

    /** 차단할 수 있는 상대. */
    enum Counterpart {
        /** 활성 회원만 (challenge.block). */
        ACTIVE_ONLY,
        /** 탈퇴한 사람도 (community). */
        WITHDRAWN_TOO
    }

    /**
     * 차단을 건다. 이미 걸었으면 아무 일도 없다. 두 사람의 계정 행을 id 순서로 잠그고 넣으므로 반응·탈퇴와 겹치면 줄을
     * 선다(apps/api/CONTRACT.md §6-18). 거는 사람이 활성이 아니면 403 {@code account_deactivated}, 상대가 없거나
     * {@code counterpart} 에 맞지 않으면 404 {@code user_not_found}.
     */
    void block(UUID blockerId, UUID blockedId, Counterpart counterpart, Instant now);

    /** 차단을 푼다. 없는 차단을 풀어도 되고, 상대가 있는지는 따지지 않는다. 푸는 사람이 활성이 아니면 403. */
    void unblock(UUID blockerId, UUID blockedId);

    /** 두 사람 사이에 어느 쪽으로든 차단이 있는가. 1:1 메시지가 보내기 전에 본다(SOMA-1039). */
    boolean blockedEitherWay(UUID first, UUID second);
}
