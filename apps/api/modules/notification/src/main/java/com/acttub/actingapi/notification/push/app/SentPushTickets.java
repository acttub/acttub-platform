package com.acttub.actingapi.notification.push.app;

import java.util.List;

/**
 * Expo 가 받아 간 푸시의 ticket 을 남기는 포트(SOMA-1238). 발송 어댑터가 부르므로 {@link PushSender} 를 쓰는 곳은 모두 저절로
 * 영수증 확인({@link PushReceiptService})에 들어간다.
 */
public interface SentPushTickets {

    /**
     * ticket 을 그 토큰 행에 묶어 남긴다. 그사이 토큰 행이 지워졌으면 남기지 않는다. 같은 ticket 이 이미 있으면 그대로 둔다.
     * 부르는 쪽의 트랜잭션과 따로 커밋한다.
     */
    void record(List<Ticket> tickets);

    /** Expo 가 {@code status=ok} 로 받은 ticket 하나와 그 메시지를 받을 토큰. */
    record Ticket(String id, String token) {
    }
}
