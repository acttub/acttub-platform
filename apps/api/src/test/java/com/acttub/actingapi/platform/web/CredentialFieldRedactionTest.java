package com.acttub.actingapi.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;

import com.acttub.actingapi.platform.observability.FailureReporter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** 자격 칸({@link CredentialField})이 있는 본문의 검증 오류에는 자격 값이 실리지 않는다. */
class CredentialFieldRedactionTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SECRET = "S3cret-" + "x".repeat(200);

    private final RequestBodyTreeValidator validator =
            new RequestBodyTreeValidator(MAPPER, new ApiErrorAdvice(MAPPER, mock(FailureReporter.class)));

    record Login(
            @NotNull @Schema(minLength = 1, maxLength = 64) String username,
            @CredentialField @NotNull @Schema(minLength = 1, maxLength = 128) String password) {
    }

    @Test
    @DisplayName("길이 초과·빠진 칸·모르는 칸 어느 오류에도 자격 값이 되돌아가지 않는다")
    void noErrorEchoesTheCredential() {
        for (String body : List.of(
                "{\"username\":\"actor\",\"password\":\"" + SECRET + "\"}",
                "{\"username\":\"" + "u".repeat(80) + "\",\"password\":\"" + SECRET + "\"}",
                "{\"password\":\"" + SECRET + "\"}",
                "{\"username\":\"actor\",\"password\":12345,\"pasword\":\"" + SECRET + "\"}")) {
            List<Map<String, Object>> errors = validator.validate(Login.class, MAPPER.readTree(body));

            assertThat(errors).as(body).isNotEmpty();
            assertThat(MAPPER.writeValueAsString(errors)).as(body).doesNotContain("S3cret");
        }
    }

    @Test
    @DisplayName("길이를 넘긴 자격 칸의 오류는 종류를 알리고 입력은 가린다")
    void tooLongCredentialKeepsTheErrorTypeAndHidesTheInput() {
        List<Map<String, Object>> errors = validator.validate(Login.class,
                MAPPER.readTree("{\"username\":\"actor\",\"password\":\"" + SECRET + "\"}"));

        assertThat(errors).singleElement().satisfies(error ->
                assertThat(error).containsEntry("type", "string_too_long").containsEntry("input", CredentialField.REDACTED));
    }
}
