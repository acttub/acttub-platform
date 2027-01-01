package com.acttub.actingapi.platform.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import com.acttub.actingapi.platform.web.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

/**
 * 운영 경로({@link AccessLevel#OPERATOR})를 여는 한 자리. 앱 계정이 아니라 운영 토큰({@code ADMIN_OPS_TOKEN})을 Bearer 로 받는다.
 *
 * <p>틀린 토큰은 주소마다 센다. 한도를 넘은 주소는 그 1분 동안 맞는 토큰이라도 받지 않는다 — 받아 주면 답이 갈려 계속 맞혀 볼 수 있다.
 * 맞는 토큰은 세지 않는다. 토큰을 주지 않은 기동에는 운영 경로가 없고, 있더라도 아무도 지나지 못한다. 거절한 답은 저장하지 않게 한다.
 */
@Component
class OperatorGate {
    static final int WRONG_PER_MINUTE = 60;

    private final FixedWindowRateLimiter limiter;
    private final ClientAddress addresses;
    private final String token;

    OperatorGate(
            FixedWindowRateLimiter limiter, ClientAddress addresses, @Value("${ADMIN_OPS_TOKEN:}") String token) {
        this.limiter = limiter;
        this.addresses = addresses;
        this.token = token;
    }

    void require(HttpServletRequest request, HttpServletResponse response) {
        FixedWindowRateLimiter.Reservation attempt =
                limiter.reserve("operator-ip:" + addresses.of(request), WRONG_PER_MINUTE);
        if (attempt == null) {
            noStore(response);
            throw new ApiException(429, "rate limit exceeded");
        }
        if (!accepts(request.getHeader(HttpHeaders.AUTHORIZATION))) {
            noStore(response);
            throw new ApiException(401, "Unauthorized");
        }
        attempt.release();
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
    }

    /** 길이가 달라도 같은 시간이 걸리도록 {@link MessageDigest#isEqual} 로 견준다. */
    private boolean accepts(String authorization) {
        return !token.isBlank() && authorization != null && MessageDigest.isEqual(
                authorization.getBytes(StandardCharsets.UTF_8), ("Bearer " + token).getBytes(StandardCharsets.UTF_8));
    }
}
