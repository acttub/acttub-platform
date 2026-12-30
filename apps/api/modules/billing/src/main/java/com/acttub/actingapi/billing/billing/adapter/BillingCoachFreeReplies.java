package com.acttub.actingapi.billing.billing.adapter;

import com.acttub.actingapi.billing.billing.app.ProStatus;
import com.acttub.actingapi.coaching.coach.app.CoachFreeReplies;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 무료 코칭 한 번의 배우 답 상한(SOMA-1131). 무료 한도가 걸리는 회원({@link ProStatus#freeLimited} — 한도 설정 켜짐,
 * Pro 아님)에게만 {@code COACHING_FREE_REPLY_LIMIT}(기본 7)을 준다. 0 이하로 두면 상한을 끈다.
 */
@Component
class BillingCoachFreeReplies implements CoachFreeReplies {
    private final ProStatus proStatus;
    private final int limit;

    BillingCoachFreeReplies(ProStatus proStatus,
            @Value("${COACHING_FREE_REPLY_LIMIT:7}") int limit) {
        this.proStatus = proStatus;
        this.limit = limit;
    }

    @Override
    public int actorReplies(UUID userId) {
        if (limit <= 0 || userId == null) return 0;
        return proStatus.freeLimited(userId) ? limit : 0;
    }
}
