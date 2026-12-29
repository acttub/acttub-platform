package com.acttub.actingapi.account.auth.app;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 매일 도는 계정 정리가 오래 쉰 게스트를 고르게 한다 (account.guest). 고르기만 하고, 파기는 탈퇴와 같은 절차가 한다. */
public interface IdleGuests {

    /**
     * 마지막 활동이 {@code lastActiveBefore} 보다 앞선 <b>활성</b> 게스트. 옮겨진 게스트는 이미 닫혀 있어
     * 고르지 않는다. 마지막 활동은 가입·토큰 발급(갱신)·올리기·대본·리딩 가운데 가장 늦은 시각이다 — 액세스 토큰이
     * 30분이라 웹을 쓰는 동안에는 토큰 발급이 계속 찍힌다. 연습은 올리기로 시작하므로 올리기 시각이 연습 시각을 대신한다.
     */
    List<UUID> find(Instant lastActiveBefore);
}
