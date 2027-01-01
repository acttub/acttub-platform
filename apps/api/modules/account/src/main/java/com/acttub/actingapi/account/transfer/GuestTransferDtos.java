package com.acttub.actingapi.account.transfer;

import com.acttub.actingapi.platform.web.CredentialField;
import java.time.Instant;

import jakarta.validation.constraints.NotNull;

final class GuestTransferDtos {
    private GuestTransferDtos() {
    }

    /** 코드는 이 응답에서만 보인다 — 서버는 해시만 저장한다. 웹은 {@code expires_in} 으로 남은 시간을 센다. */
    record TransferCodeResponse(String code, long expiresIn, Instant expiresAt) {
    }

    record GuestTransferRequest(
            @NotNull @CredentialField String code,
            // 409 memory_choice_required 를 받은 뒤에만 싣는다.
            MemoryChoice memoryChoice) {
    }

    /** 회원과 게스트 둘 다 배우 기억이 있을 때 어느 쪽을 둘지. 고른 쪽만 남는다. */
    enum MemoryChoice {
        member,
        guest
    }

    record GuestTransferResponse(boolean transferred) {
    }
}
