package com.acttub.actingapi.billing.invite.adapter.web;

import java.time.Instant;

import com.acttub.actingapi.billing.invite.app.InviteService.View;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/** 친구 초대(SOMA-865) 요청·응답. 상대가 누구인지(이름·id)는 싣지 않는다. */
final class InviteDtos {
    private InviteDtos() {
    }

    @Schema(name = "InviteRedeemRequest", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    record RedeemRequest(@Size(max = 32) @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 32,
            description = "받은 초대 코드. 대소문자·띄어쓰기·하이픈은 서버가 가린다") String code) {
    }

    @Schema(name = "InviteMe", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record MeResponse(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
            @JsonProperty("can_redeem") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canRedeem,
            @JsonProperty("redeem_until") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
            Instant redeemUntil,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean redeemed,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean rewarded,
            @JsonProperty("reward_count") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int rewardCount) {

        static MeResponse of(View view) {
            return new MeResponse(view.code(), view.canRedeem(), view.redeemUntil(), view.redeemed(), view.rewarded(),
                    view.rewardCount());
        }
    }
}
