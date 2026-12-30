package com.acttub.actingapi.account.auth.app;

import java.util.UUID;

/**
 * 회원의 푸시 토큰을 전부 지운다 (account.notification).
 *
 * <p>부르는 쪽은 둘이다. 알림 토글 셋을 다 끌 때는 "셋 다 꺼짐"과 "토큰 없음"이 한 트랜잭션이어야 꺼 놓고도 알림이 오는 틈이
 * 생기지 않는다. 두 곳이 같은 세션을 쥔 것이 드러나 모두 끊을 때는 남이 등록한 기기로 알림이 계속 가지 않게 한다. 어느 쪽이든
 * 진짜 기기는 앱이 다시 등록한다.
 *
 * <p>선언이 {@code auth} 에 있는 까닭은 {@link AccountErasure} 와 같다.
 */
public interface PushTokenRevocation {

    /** 부르는 쪽의 트랜잭션에 참여한다. */
    void revokeAllOf(UUID userId);
}
