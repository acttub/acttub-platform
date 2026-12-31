package com.acttub.actingapi.support;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import java.util.List;

import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

/** 임의 포트를 로컬에만 열고 시험마다 응답과 호출 기록을 비운다. */
public final class LocalHttp {
    private LocalHttp() { }

    public static WireMockConfiguration options() {
        // 기존 HttpServer처럼 HTTP/1.1로 받는다. JDK의 스트리밍 POST는 h2c 전환 중 연결이 끊긴다.
        return wireMockConfig().dynamicPort().bindAddress("127.0.0.1").http2PlainDisabled(true);
    }

    public static WireMockExtension server() {
        return WireMockExtension.newInstance().options(options()).build();
    }

    /** WireMock이 최신 것부터 주는 요청을 보낸 순서로 돌려놓는다. */
    public static List<LoggedRequest> requests(WireMockExtension server) {
        return server.getAllServeEvents().reversed().stream().map(ServeEvent::getRequest).toList();
    }
}
