package com.acttub.actingapi.notification.push.app;

import java.util.UUID;

/**
 * 초대 보상(Pro 1개월)이 지급된 직후 받은 사람에게 알린다(SOMA-865). {@link PushService} 가 구현한다.
 *
 * <p>부르는 쪽은 결제·권한 도메인의 {@code invite} 다. 선언이 여기 있는 것은 화살표가 결제·권한 → 알림 한 방향이어야 해서다 —
 * 초대 쪽에 두면 알림 → 결제·권한 → 운영 콘텐츠 → 챌린지·커뮤니티 → 알림으로 돈다(모듈 순서는 {@code settings.gradle.kts}).
 *
 * <p>알림은 지급에 영향을 주면 안 된다. {@code InviteService} 가 지급이 커밋된 <b>뒤에</b> 부르고, 던져진 예외는 보고만 한다.
 */
public interface InviteRewardListener {

    /** @param asInviter 초대한 사람으로 받았으면 true, 초대받은 사람(첫 연습을 끝낸 사람)이면 false */
    void onInviteRewarded(UUID userId, boolean asInviter);
}
