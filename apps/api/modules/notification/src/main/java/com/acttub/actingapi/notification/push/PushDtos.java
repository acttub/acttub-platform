package com.acttub.actingapi.notification.push;

import com.acttub.actingapi.platform.web.CredentialField;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

final class PushDtos {
    private PushDtos() {
    }

    record RegisterPushTokenRequest(
            @NotNull
            @CredentialField
            @Schema(minLength = 1, maxLength = 512)
            String token,
            @NotNull
            @Schema(allowableValues = {"ios", "android"})
            String platform) {
    }

    record UnregisterPushTokenRequest(
            @NotNull
            @CredentialField
            @Schema(minLength = 1, maxLength = 512)
            String token) {
    }

    record RecordPushOpenRequest(
            @NotNull
            @Schema(minLength = 1, maxLength = 40)
            String kind,
            @Schema(maxLength = 40, nullable = true)
            String reminderKind,
            @Schema(maxLength = 60, nullable = true)
            String templateId,
            @Schema(allowableValues = {"ios", "android"}, nullable = true)
            String platform) {
    }
}
