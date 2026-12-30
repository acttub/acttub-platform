package com.acttub.actingapi.community.challenge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** challenge.browse: 목록 커서는 같은 요청자·탭·검색에서만 다시 쓰고, 고친 값은 거절한다. */
class ChallengeCursorTest {
    final UUID viewer = UUID.randomUUID();
    final UUID card = UUID.randomUUID();

    static String b64(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    String raw(String version, String tab, UUID who, String search, String at, String likes, String entries) {
        return b64(String.join("|", version, tab, who.toString(), b64(search), at, card.toString(), likes, entries));
    }

    @Test void aCursorDecodesOnlyForTheSameScope() {
        assertThat(ChallengeRepository.Position.decode(null, "popular", viewer, "")).isNull();
        assertThat(ChallengeRepository.Position.decode(" ", "popular", viewer, "")).isNull();
        assertThat(ChallengeRepository.Position.decode(raw("1", "popular", viewer, "가지", "2026-10-01T00:00:00Z", "3", "4"), "popular", viewer, "가지"))
                .isEqualTo(new ChallengeRepository.Position(Instant.parse("2026-10-01T00:00:00Z"), card, 3, 4));
        assertThatThrownBy(() -> ChallengeRepository.Position.decode("a".repeat(4097), "popular", viewer, "")).hasMessage("cursor too long");
        assertThatThrownBy(() -> ChallengeRepository.Position.decode(raw("2", "popular", viewer, "", "2026-10-01T00:00:00Z", "0", "0"), "popular", viewer, ""))
                .hasMessage("cursor scope changed");
        assertThatThrownBy(() -> ChallengeRepository.Position.decode(raw("1", "latest", viewer, "", "2026-10-01T00:00:00Z", "0", "0"), "popular", viewer, ""))
                .hasMessage("cursor scope changed");
        assertThatThrownBy(() -> ChallengeRepository.Position.decode(raw("1", "popular", UUID.randomUUID(), "", "2026-10-01T00:00:00Z", "0", "0"), "popular", viewer, ""))
                .hasMessage("cursor scope changed");
        assertThatThrownBy(() -> ChallengeRepository.Position.decode(b64("1|popular"), "popular", viewer, "")).hasMessage("cursor scope changed");
        assertThatThrownBy(() -> ChallengeRepository.Position.decode(raw("1", "popular", viewer, "가지", "2026-10-01T00:00:00Z", "0", "0"), "popular", viewer, "돌아와"))
                .hasMessage("cursor search changed");
    }

    @Test void tamperedCountsOrDatesAreRejected() {
        assertThatThrownBy(() -> ChallengeRepository.Position.decode(raw("1", "popular", viewer, "", "2026-10-01T00:00:00Z", "-1", "0"), "popular", viewer, ""))
                .hasMessage("invalid cursor counts");
        assertThatThrownBy(() -> ChallengeRepository.Position.decode(raw("1", "popular", viewer, "", "2026-10-01T00:00:00Z", "0", "-1"), "popular", viewer, ""))
                .hasMessage("invalid cursor counts");
        assertThatThrownBy(() -> ChallengeRepository.Position.decode(raw("1", "popular", viewer, "", "-1000000-01-01T00:00:00Z", "0", "0"), "popular", viewer, ""))
                .hasMessage("invalid cursor date");
        assertThatThrownBy(() -> ChallengeRepository.Position.decode(raw("1", "popular", viewer, "", "+1000000-01-01T00:00:00Z", "0", "0"), "popular", viewer, ""))
                .hasMessage("invalid cursor date");
    }
}
