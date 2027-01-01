package com.acttub.actingapi.billing.invite;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/** 친구 초대(SOMA-865) 요청·응답. 상대가 누구인지(이름·id)는 싣지 않는다. */
final class InviteDtos {
    private InviteDtos() {
    }

    record InviteRedeemRequest(@Size(max = 32) @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 32,
            description = "받은 초대 코드. 대소문자·띄어쓰기·하이픈은 서버가 가린다") String code) {
    }

    /**
     * 내 초대 상태.
     *
     * @param canRedeem 지금 코드를 넣을 수 있음(아직 안 넣었고 가입 뒤 기간 안)
     * @param redeemUntil 넣을 수 있는 마지막 시각. 넣을 수 없으면 null
     * @param rewardCount 친구 초대로 받은 Pro 기간 수(앱이 늘어난 것을 보고 지급 이벤트를 남긴다)
     * @param proUntil 초대 보상을 받은 사람의 Pro 기간이 끝나는 때. 받은 적이 없거나 이미 끝났으면 null
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record InviteMe(String code, boolean canRedeem, @Schema(nullable = true) Instant redeemUntil, boolean redeemed,
            boolean rewarded, int rewardCount, @Schema(nullable = true) Instant proUntil) {
    }
}
