package com.acttub.actingapi.platform.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.math.BigInteger;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/** 정수 칸이 받는 값과 거절하는 값. 거절은 숫자를 펼치지 않고 하므로 아무리 큰 수라도 바로 끝난다. */
class ExactIntegerDeserializerTest {
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .addModule(new SimpleModule()
                    .addDeserializer(Byte.class, ExactIntegerDeserializer.bytes())
                    .addDeserializer(Short.class, ExactIntegerDeserializer.shorts())
                    .addDeserializer(Integer.class, ExactIntegerDeserializer.integers())
                    .addDeserializer(Long.class, ExactIntegerDeserializer.longs())
                    .addDeserializer(BigInteger.class, ExactIntegerDeserializer.bigIntegers()))
            .build();

    @Test
    @DisplayName("소수부가 0인 표기와 숫자 문자열은 그대로 받는다")
    void acceptsExactIntegersInEveryNotation() {
        assertThat(MAPPER.readValue("12.0", Integer.class)).isEqualTo(12);
        assertThat(MAPPER.readValue("1e2", Integer.class)).isEqualTo(100);
        assertThat(MAPPER.readValue("120e-1", Integer.class)).isEqualTo(12);
        assertThat(MAPPER.readValue("\"12\"", Integer.class)).isEqualTo(12);
        assertThat(MAPPER.readValue("\"  12 \"", Integer.class)).isEqualTo(12);
        assertThat(MAPPER.readValue("0e10", Integer.class)).isZero();
        assertThat(MAPPER.readValue("\"0e-999999999\"", Integer.class)).isZero();
        assertThat(MAPPER.readValue("-128", Byte.class)).isEqualTo(Byte.MIN_VALUE);
        assertThat(MAPPER.readValue("32767", Short.class)).isEqualTo(Short.MAX_VALUE);
        assertThat(MAPPER.readValue("-2147483648", Integer.class)).isEqualTo(Integer.MIN_VALUE);
        assertThat(MAPPER.readValue("9223372036854775807", Long.class)).isEqualTo(Long.MAX_VALUE);
        assertThat(MAPPER.readValue("1e999", BigInteger.class)).isEqualTo(BigInteger.TEN.pow(999));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1e999999999", "-1e999999999", "1e-999999999", "\"1e999999999\"", "\"1e-999999999\"", "1e1000",
        "0.5", "\"0.5\""})
    @DisplayName("담을 수 없는 크기와 소수부는 어느 정수 칸이든 펼치지 않고 거절한다")
    void refusesWhatDoesNotFitWithoutExpandingIt(String json) {
        for (Class<?> type : List.of(Byte.class, Short.class, Integer.class, Long.class, BigInteger.class)) {
            refused(json, type);
        }
    }

    @Test
    @DisplayName("범위를 막 넘은 값과 아주 긴 숫자 문자열도 거절한다")
    void refusesJustOutOfRangeAndOverlongText() {
        refused("128", Byte.class);
        refused("2147483648", Integer.class);
        refused("9223372036854775808", Long.class);
        refused("\"" + "1".repeat(3_000_000) + "\"", BigInteger.class);
    }

    private static void refused(String json, Class<?> type) {
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertThatThrownBy(() -> MAPPER.readValue(json, type))
                .as(type.getSimpleName())
                .isInstanceOf(InvalidFormatException.class));
    }
}
