package com.acttub.actingapi.billing.billing.adapter;

import java.util.UUID;

import com.acttub.actingapi.billing.billing.app.ProStatus;
import com.acttub.actingapi.coaching.practice.app.CoachingPlan;
import com.acttub.actingapi.reading.reading.app.VoicePlan;
import com.acttub.actingapi.reading.reading.app.script.ScriptPlan;
import org.springframework.stereotype.Component;

/**
 * 무료 한도가 걸리는가(SOMA-818) — 코칭(하루 3회차)과 리딩 대본(3개), 대본 만들기(하루 3개, SOMA-1210). 결제 기능이 열려 있고
 * {@code BILLING_FREE_LIMITS_ENABLED=true} 이고 Pro 가 아닐 때만 true 다. 플래그가 꺼져 있으면 DB 를 읽지 않는다.
 */
@Component
class BillingPlanLimits implements CoachingPlan, ScriptPlan, VoicePlan {
    private final ProStatus proStatus;

    BillingPlanLimits(ProStatus proStatus) {
        this.proStatus = proStatus;
    }

    @Override
    public boolean freeLimited(UUID userId) {
        return proStatus.freeLimited(userId);
    }

    /** 리딩 고품질 목소리를 무료 기간 뒤에도 쓸 수 있는가 — 결제했거나 서버가 준 Pro 기간 안이면 true. */
    @Override
    public boolean pro(UUID userId) {
        return proStatus.pro(userId);
    }
}
