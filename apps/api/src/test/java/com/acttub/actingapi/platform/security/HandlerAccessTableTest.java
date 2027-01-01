package com.acttub.actingapi.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class HandlerAccessTableTest {

    private static final Path TABLE = Path.of("src/test/resources/handler-access-table.txt");
    private static final Path ACTUAL = Path.of("build/handler-access-table.txt");

    private static final String HEADER = """
            # 핸들러마다 요청 배관의 판정. HandlerAccessTableTest 가 이 파일을 코드와 대조한다.
            #
            # 줄: <메서드> <경로 패턴> <동의 게이트> <토큰> <버전 헤더>
            # 동의 게이트: ConsentGateInterceptor 가 컨트롤러 앞에서 부르는 AccessGate 단계. operator 는 운영 토큰(OperatorGate), - 는 게이트 밖이다.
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
        new ConsentGateInterceptor(new RecordingGate(called), RecordingGate.operators(called))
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
}
