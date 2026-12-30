package com.acttub.actingapi.platform.http;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * 바깥 API 를 부르는 {@link RestClient} 는 여기서만 만든다({@code RestClientsTest} 가 다른 자리를 막는다).
 *
 * <p>JSON 은 코드가 직접 만드는 다른 매퍼와 같은 규칙(Jackson 2 기본값의 Jackson 3)으로 읽고 쓴다. Spring 의
 * {@code RestClient.builder()} 는 Boot 설정을 거치지 않고 Jackson 3 기본값의 매퍼를 써서, 레코드 본문의 속성을
 * 알파벳 순으로 쓰고 뒤에 붙은 토큰을 거부하는 등 다른 JSON 경로와 규칙이 갈린다.
 */
public final class RestClients {

    private RestClients() {
    }

    /**
     * 연결과 답을 기다리는 시한을 둔 클라이언트. 바깥 서버가 답하지 않을 때 요청 스레드가 묶이지 않게 한다.
     * OpenAI 호출({@code RestClientOpenAiTransport})만 HTTP/2 를 그대로 쓰려고 따로 만든다. 시한은 거기에도 있다.
     *
     * <p>HTTP/1.1 로 고정한다. JDK 의 기본값은 HTTP/2 라 {@code http://} 주소에 업그레이드 헤더(h2c)를 붙이는데, 그것을 받으면 응답
     * 없이 연결을 닫는 서버가 있다(홈서버 Langfuse, 2026-09-13). 다른 주소로 넘기는 답은 따라가지 않는다 — 인증 헤더를 실은 요청이 우리가
     * 정하지 않은 곳으로 가지 않게 한다.
     */
    public static RestClient.Builder builder(Duration connect, Duration read) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(connect)
                .build());
        factory.setReadTimeout(read);
        return builder().requestFactory(factory);
    }

    public static RestClient.Builder builder() {
        return RestClient.builder().configureMessageConverters(converters -> converters.withJsonConverter(
                new JacksonJsonHttpMessageConverter(JsonMapper.builderWithJackson2Defaults().build())));
    }
}
