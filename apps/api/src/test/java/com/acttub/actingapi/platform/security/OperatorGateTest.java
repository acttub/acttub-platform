package com.acttub.actingapi.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicLong;

import com.acttub.actingapi.platform.web.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class OperatorGateTest {
    private final AtomicLong nanos = new AtomicLong();
    private final OperatorGate gate = gate("ops-token");

    @Test
    @DisplayName("운영 토큰과 글자까지 같은 Bearer 만 연다")
    void opensOnlyWithTheExactToken() {
        gate.require(request("203.0.113.7", "Bearer ops-token"), new MockHttpServletResponse());

        for (String wrong : new String[] {null, "", "Bearer", "Bearer ", "Bearer nope", "ops-token", "bearer ops-token",
                "Bearer ops-token2"}) {
            refused(gate, request("203.0.113.7", wrong), 401, "Unauthorized");
        }
    }

    @Test
    @DisplayName("토큰을 주지 않은 기동에서는 아무도 지나지 못한다")
    void staysShutWithoutAConfiguredToken() {
        for (String unset : new String[] {"", "  "}) {
            for (String attempt : new String[] {null, "", "Bearer", "Bearer ", "Bearer   "}) {
                refused(gate(unset), request("203.0.113.7", attempt), 401, "Unauthorized");
            }
        }
    }

    @Test
    @DisplayName("틀린 토큰만 주소마다 세고, 한도를 넘은 주소는 그 1분 동안 맞는 토큰도 받지 않는다")
    void countsWrongTokensPerAddress() {
        for (int attempt = 0; attempt < OperatorGate.WRONG_PER_MINUTE * 2; attempt++) {
            gate.require(request("203.0.113.7", "Bearer ops-token"), new MockHttpServletResponse());
        }
        for (int attempt = 0; attempt < OperatorGate.WRONG_PER_MINUTE; attempt++) {
            refused(gate, request("203.0.113.7", "Bearer nope"), 401, "Unauthorized");
        }

        refused(gate, request("203.0.113.7", "Bearer nope"), 429, "rate limit exceeded");
        refused(gate, request("203.0.113.7", "Bearer ops-token"), 429, "rate limit exceeded");
        gate.require(request("203.0.113.8", "Bearer ops-token"), new MockHttpServletResponse());

        nanos.addAndGet(60_000_000_000L);
        gate.require(request("203.0.113.7", "Bearer ops-token"), new MockHttpServletResponse());
    }

    private OperatorGate gate(String token) {
        return new OperatorGate(new FixedWindowRateLimiter(nanos::get), new ClientAddress(""), token);
    }

    private static void refused(OperatorGate gate, HttpServletRequest request, int status, String detail) {
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThatThrownBy(() -> gate.require(request, response))
                .as("Authorization: %s", request.getHeader("Authorization"))
                .isInstanceOfSatisfying(ApiException.class, blocked -> {
                    assertThat(blocked.status()).isEqualTo(status);
                    assertThat(blocked).hasMessage(detail);
                });
        assertThat(response.getHeader("Cache-Control")).isEqualTo("private, no-store");
    }

    private static HttpServletRequest request(String address, String authorization) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v2/admin/sessions");
        request.setRemoteAddr(address);
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        return request;
    }
}
