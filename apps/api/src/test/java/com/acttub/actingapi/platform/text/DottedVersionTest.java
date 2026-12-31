package com.acttub.actingapi.platform.text;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DottedVersionTest {

    @Test
    void comparesPartsAsNumbers() {
        assertThat(DottedVersion.compare("0.1.10", "0.1.9").getAsInt()).isPositive();
        assertThat(DottedVersion.compare("0.1.9", "0.1.10").getAsInt()).isNegative();
        assertThat(DottedVersion.compare("10.0.0", "9.99.99").getAsInt()).isPositive();
        assertThat(DottedVersion.compare("1.0", "1.0.0").getAsInt()).isZero();
        assertThat(DottedVersion.compare("1.0.1", "1.0").getAsInt()).isPositive();
        assertThat(DottedVersion.compare("0.1", "0.1.1").getAsInt()).isNegative();
    }

    @Test
    void anythingButDottedNumbersIsNotAVersion() {
        for (String text : new String[] {null, "", "0.1.", "v0.1.3", "0.1.3-beta", "0.1.beta", " 1.2"}) {
            assertThat(DottedVersion.valid(text)).as(text).isFalse();
            assertThat(DottedVersion.compare(text, "0.1.2")).as(text).isEmpty();
            assertThat(DottedVersion.compare("0.1.2", text)).as(text).isEmpty();
        }
        assertThat(DottedVersion.valid("12")).isTrue();
        assertThat(DottedVersion.valid("0.1.3")).isTrue();
    }

    @Test
    void aVersionLongerThanTheLimitIsInvalidWithoutReachingTheRegex() {
        // 길이를 먼저 보지 않으면 StackOverflowError 가 난다
        assertThat(DottedVersion.valid("1.".repeat(50_000) + "1")).isFalse();
        assertThat(DottedVersion.valid("1".repeat(64))).isTrue();
        assertThat(DottedVersion.valid("1".repeat(65))).isFalse();
    }
}
