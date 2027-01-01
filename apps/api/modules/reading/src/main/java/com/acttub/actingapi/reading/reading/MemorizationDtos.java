package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.MemorizationStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

final class MemorizationDtos {
    private MemorizationDtos() {
    }

    /** 배우가 남기는 표시 — "이 대사 외웠어요"({@code memorized})·"아직 헷갈려요"({@code not_yet}). */
    record ReadingMemorizationRequest(@NotNull ReadingMemorizationStatusInput status) {
    }

    /** 값 이름은 DB CHECK 값이자 API 값이다({@link MemorizationStatus}). */
    enum ReadingMemorizationStatusInput {
        memorized,
        not_yet
    }

    /** 줄 하나의 표시. 행이 없는 줄은 목록에 없다 — 아직 표시하지 않은 줄이다. */
    record ReadingLineMemorization(UUID lineId, @Schema(implementation = MemorizationStatus.class) String status,
            Instant updatedAt) {
    }
}
