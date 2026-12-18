package com.acttub.actingapi.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 핸들러마다 요청 배관의 세 판정이 무엇인지 적은 표({@code handler-access-table.txt})를 코드와 대조한다.
 *
 * <p>공개 경로 표 세 곳을 핸들러의 접근 등급 표시 하나로 옮기는 동안(SOMA-1324) 이 표가 「어느 경로가 열려 있는가」의
 * 기준선이다. 표를 옮기는 변경은 이 파일을 바꾸지 않아야 한다. 값은 표를 읽지 않고 실제 인터셉터와 필터를 불러 얻는다.
 */
class HandlerAccessTableTest {

    private static final Path TABLE = Path.of("src/test/resources/handler-access-table.txt");
    private static final Path ACTUAL = Path.of("build/handler-access-table.txt");

    private static final String HEADER = """
            # 핸들러마다 요청 배관의 판정. HandlerAccessTableTest 가 이 파일을 코드와 대조한다.
            #
            # 줄: <메서드> <경로 패턴> <동의 게이트> <토큰> <버전 헤더>
            # 동의 게이트: ConsentGateInterceptor 가 컨트롤러 앞에서 부르는 AccessGate 단계. - 는 게이트 밖이다.
            # 토큰: Authorization 이 붙어 온 요청을 AccessTokenFilter 가 검증하는가(verify). skip 이면 읽지 않는다.
            # 버전 헤더: X-Acttub-Client 가 없으면 ClientVersionFilter 가 426 으로 막는가(require). skip 이면 보지 않는다.
            # 다르면 build/handler-access-table.txt 에 지금 코드의 표가 있다. 뜻한 변경이면 그 파일로 바꾼다.
            """;

    @Test
    void tableMatchesTheCode() throws IOException {
        List<String> lines = new ArrayList<>();
        for (HandlerRoutes.Route route : HandlerRoutes.all()) {
            lines.add(route + " " + consentGate(route) + " " + token(route) + " " + clientVersion(route));
        }
        String actual = HEADER + String.join("\n", lines) + "\n";
        Files.createDirectories(ACTUAL.getParent());
        Files.writeString(ACTUAL, actual);

        assertThat(actual)
                .as("핸들러의 접근 판정이 %s 와 다르다. 뜻한 변경이면 cp %s %s", TABLE, ACTUAL, TABLE)
                .isEqualTo(Files.readString(TABLE));
    }

    private static String consentGate(HandlerRoutes.Route route) {
        List<String> called = new ArrayList<>();
        new ConsentGateInterceptor(new RecordingGate(called))
                .preHandle(request(route), new MockHttpServletResponse(), route.handler());
        assertThat(called).as("%s 에서 게이트를 한 번만 불러야 한다", route).hasSizeLessThanOrEqualTo(1);
        return called.isEmpty() ? "-" : called.get(0);
    }

    private static String token(HandlerRoutes.Route route) {
        MockHttpServletRequest request = request(route);
        request.addHeader("Authorization", "Bearer token");
        return new AccessTokenFilter(null).shouldNotFilter(request) ? "skip" : "verify";
    }

    private static String clientVersion(HandlerRoutes.Route route) {
        return new ClientVersionFilter().shouldNotFilter(request(route)) ? "skip" : "require";
    }

    private static MockHttpServletRequest request(HandlerRoutes.Route route) {
        return new MockHttpServletRequest(route.method(), route.samplePath());
    }

    /** 어느 단계를 불렀는지만 적는다. */
    private static final class RecordingGate extends AccessGate {
        private final List<String> called;

        RecordingGate(List<String> called) {
            super(null, null, null, null);
            this.called = called;
        }

        @Override
        public AuthenticatedUser gatedUser(HttpServletRequest request) {
            called.add("gatedUser");
            return null;
        }

        @Override
        public AuthenticatedUser consentedUser(HttpServletRequest request) {
            called.add("consentedUser");
            return null;
        }

        @Override
        public AuthenticatedUser privacyConsentedUser(HttpServletRequest request) {
            called.add("privacyConsentedUser");
            return null;
        }

        @Override
        public AuthenticatedUser guestUser(HttpServletRequest request) {
            called.add("guestUser");
            return null;
        }
    }
}
