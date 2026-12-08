package com.acttub.actingapi.notification.push.app;

import java.util.UUID;

/**
 * 새 1:1 메시지를 받는 사람에게 알린다(SOMA-1039). {@link PushService} 가 구현한다.
 *
 * <p>부르는 쪽은 챌린지·커뮤니티 도메인의 {@code message} 다. {@link PushService} 를 바로 받지 않는 것은 그 클래스가 연습 코칭·대본
 * 리딩의 Port 도 구현해서다. 그것을 받으면 메시지 쪽이 쓰지 않는 그 도메인들까지 보여야 컴파일된다(ADR-042).
 */
public interface DirectMessageListener {

    void onDirectMessage(UUID recipientId, UUID conversationId, String senderName);
}
