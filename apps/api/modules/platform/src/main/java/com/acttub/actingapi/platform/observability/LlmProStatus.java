package com.acttub.actingapi.platform.observability;

import java.util.UUID;

/**
 * AI 호출 기록에 다는 「Pro 인가」(SOMA-1331). 판정은 결제 모듈이 한다 — platform 은 위 모듈을 모르므로 Port 로 묻는다.
 * 구현이 없거나 묻다 실패하면 기록에 달지 않는다.
 */
public interface LlmProStatus {

    boolean pro(UUID userId);
}
