package com.acttub.actingapi.billing.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 무료 한도 판정(SOMA-818) — 설정이 켜져 있고 Pro 가 아니면 모두에게 걸린다. */
class FreeLimitsTest {
    static final String CLIENT = "test_ck_abcdefgh12345678";
    static final String SECRET = "test_sk_abcdefgh12345678";

    final MutableClock clock = new MutableClock(Instant.parse("2026-12-10T01:00:00Z"));
    final InMemoryBillingRepository repository = new InMemoryBillingRepository();
    final UUID user = UUID.randomUUID();

    ProStatus status(boolean limits) {
        return new ProStatus(new BillingSettings(true, false, limits, "https://dev.acttub.com",
                "https://acttub.com/pricing/result", CLIENT, SECRET), repository.ledger, clock);
    }

    @Test
    @DisplayName("Pro 가 아니면 한도가 걸리고 응답의 limits_enforced 도 true 다")
    void freeMembersAreLimited() {
        ProStatus status = status(true);
        assertThat(status.freeLimited(user)).isTrue();
        assertThat(status.view(user).limitsEnforced()).isTrue();
    }

    @Test
    @DisplayName("Pro 는 한도가 없고, 받은 기간이 끝나면 다시 걸린다")
    void proIsNotLimited() {
        ProStatus status = status(true);
        repository.grant(user, clock.instant().minusSeconds(60), clock.instant().plus(Duration.ofDays(1)));
        assertThat(status.freeLimited(user)).isFalse();

        clock.advance(Duration.ofDays(1));
        assertThat(status.freeLimited(user)).isTrue();
    }

    @Test
    @DisplayName("설정이 꺼져 있으면 누구도 한도가 없고 응답도 false 다")
    void flagOff() {
        ProStatus status = status(false);
        assertThat(status.freeLimited(user)).isFalse();
        assertThat(status.view(user).limitsEnforced()).isFalse();
    }
}
