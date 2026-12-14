package com.acttub.actingapi.notification.push.app;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 보낸 푸시의 영수증을 읽는 포트(SOMA-1238). 구현은 Expo Push API 의 getReceipts({@code adapter/expo})다. */
public interface PushReceiptReader {

    /**
     * @return ticket id → 영수증. 아직 영수증이 나오지 않은 id 는 없다. 조회 자체가 실패하면(HTTP 오류·연결 실패·읽지 못한 답)
     *         빈 값이다 — 구현이 그 실패를 보고하고, 부르는 쪽은 ticket 을 남겨 다음 회차에 다시 읽는다
     */
    Optional<Map<String, Receipt>> read(List<String> ticketIds);

    /** 영수증 하나. {@code error} 는 실패의 종류(Expo 의 {@code details.error})이고 전달됐으면 null 이다. */
    record Receipt(Outcome outcome, String error) {
        public static final Receipt DELIVERED = new Receipt(Outcome.DELIVERED, null);
    }

    enum Outcome {
        /** 애플·구글에 넘겼다. */
        DELIVERED,
        /** 그 기기는 더는 받을 수 없다(앱을 지웠거나 다시 깔았다). 토큰을 지운다. */
        DEVICE_NOT_REGISTERED,
        /** 그 밖의 실패(너무 큰 메시지, 한도 초과, 자격 오류 등). 토큰은 두고 종류만 보고한다. */
        FAILED
    }
}
