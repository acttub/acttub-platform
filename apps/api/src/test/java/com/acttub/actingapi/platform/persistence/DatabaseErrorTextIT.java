package com.acttub.actingapi.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * DB 오류 글에는 이용자가 넣은 값이 없다. 오류 글은 Sentry 로 나간다. 값을 빼는 드라이버 설정({@code logServerErrorDetail})이 실제
 * 연결에 걸리는지, 제약 이름으로 겹침을 알아보는 {@link UniqueViolation} 이 그대로 되는지 본다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
class DatabaseErrorTextIT {
    private static final String INSERT = "INSERT INTO push_tokens(user_id,token,platform) VALUES (?,?,'ios')";
    private static final String VALUE = "actor-typed-this";

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void refusedValuesStayOutOfTheErrorTextWhileTheConstraintIsStillKnown() {
        UUID user = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", user);
        jdbc.update(INSERT, user, VALUE);

        Throwable single = catchThrowable(() -> jdbc.update(INSERT, user, VALUE));
        Throwable batch = catchThrowable(() -> jdbc.batchUpdate(INSERT, List.<Object[]>of(new Object[] {user, VALUE})));

        for (Throwable failure : List.of(single, batch)) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                assertThat(cause.getMessage()).doesNotContain(VALUE).doesNotContain(user.toString());
            }
            assertThat(failure).hasMessageContaining("push_tokens_token_key");
        }
        assertThat(UniqueViolation.of(single, "push_tokens_token_key")).isTrue();
    }
}
