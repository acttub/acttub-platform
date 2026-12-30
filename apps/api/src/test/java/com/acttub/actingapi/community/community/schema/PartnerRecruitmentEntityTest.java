package com.acttub.actingapi.community.community.schema;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PartnerRecruitmentEntityTest {

    /** DB 는 나노초를 반올림하므로, 자르지 않으면 처음 마감한 응답과 다시 읽은 값이 1마이크로초 다르다. */
    @Test
    @DisplayName("마감한 시각은 DB 가 담는 마이크로초까지고, 다시 마감해도 처음 시각이다")
    void closedAtIsKeptAtTheDatabasePrecision() {
        PartnerRecruitmentEntity row = new PartnerRecruitmentEntity(UUID.randomUUID(), "상대역", "저녁", "online");

        row.close(Instant.parse("2026-12-23T10:00:00.123456789Z"));
        row.close(Instant.parse("2026-12-24T10:00:00Z"));

        assertThat(row.getStatus()).isEqualTo("closed");
        assertThat(row.getClosedAt()).isEqualTo(Instant.parse("2026-12-23T10:00:00.123456Z"));
    }
}
