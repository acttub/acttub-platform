package com.acttub.actingapi.integration.slack;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import com.acttub.actingapi.platform.http.RestClients;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Slack 「#사용자-문의」 채널에 글을 올린다(Incoming Webhook, SUPPORT_SLACK_WEBHOOK_URL). 문의(SOMA-1032)·앱 안
 * 신고(SOMA-1042)·사람이 환불할 결제(billing.subscription)가 같은 채널을 쓴다. 주소가 없으면(로컬·테스트) 아무것도 하지 않는다. 요청을 늦추지 않게 따로 보내고,
 * 실패는 로그만 남긴다 — 이 클래스는 예외를 밖으로 던지지 않는다. 웹후크 주소는 로그에 싣지 않는다. 받았다는 확인이 필요한 쪽(환불
 * 알림)은 {@link #post(String, String, Runnable)} 로 Slack 이 2xx 로 받은 뒤에 할 일을 넘긴다.
 */
@Component
public class SupportSlackChannel {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Logger log = LoggerFactory.getLogger(SupportSlackChannel.class);

    private final String webhookUrl;
    private final RestClient http;
    private final ExecutorService sender;

    @Autowired
    public SupportSlackChannel(@Value("${SUPPORT_SLACK_WEBHOOK_URL:}") String webhookUrl) {
        this(webhookUrl, builder(), Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "support-slack");
            t.setDaemon(true);
            return t;
        }));
    }

    public SupportSlackChannel(String webhookUrl, RestClient.Builder http, ExecutorService sender) {
        this.webhookUrl = webhookUrl == null ? "" : webhookUrl.strip();
        this.http = http.build();
        this.sender = sender;
    }

    private static RestClient.Builder builder() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(TIMEOUT)
                .build());
        factory.setReadTimeout(TIMEOUT);
        return RestClients.builder().requestFactory(factory);
    }

    public boolean enabled() {
        return webhookUrl.startsWith("https://hooks.slack.com/");
    }

    /** {@code what} 은 로그에만 쓰는 짧은 표시(예: {@code inquiry id=…}). 개인정보를 넣지 않는다. */
    public void post(String text, String what) {
        post(text, what, null);
    }

    /**
     * {@link #post(String, String)} 와 같이 따로 보내고, Slack 이 2xx 로 받았을 때만 보낸 스레드에서 {@code delivered} 를 부른다. 꺼져
     * 있거나 보내지 못했으면(일꾼이 받지 않음·네트워크·2xx 가 아닌 응답) 부르지 않는다. {@code delivered} 가 던진 예외는 보내기 실패와
     * 다른 로그로 남기고 삼킨다.
     */
    public void post(String text, String what, Runnable delivered) {
        if (!enabled() || text == null) {
            return;
        }
        try {
            sender.execute(() -> send(text, what, delivered));
        } catch (RuntimeException e) {
            log.warn("support slack notify skipped {} reason={}", what, e.getClass().getSimpleName());
        }
    }

    private void send(String text, String what, Runnable delivered) {
        try {
            HttpStatusCode status = http.post().uri(webhookUrl).contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("text", text)).retrieve().toBodilessEntity().getStatusCode();
            if (!status.is2xxSuccessful()) {
                log.warn("support slack notify failed {} status={}", what, status.value());
                return;
            }
        } catch (RuntimeException e) {
            log.warn("support slack notify failed {} reason={}", what, e.getClass().getSimpleName());
            return;
        }
        if (delivered == null) {
            return;
        }
        try {
            delivered.run();
        } catch (RuntimeException e) {
            log.warn("support slack delivered callback failed {} reason={}", what, e.getClass().getSimpleName());
        }
    }

    /** 앞 {@code max} 글자(코드포인트)만 남기고 잘렸으면 「…」를 붙인 뒤, 줄마다 Slack 인용(>)을 붙인다. */
    public static String quote(String text, int max) {
        String body = text == null ? "" : text.strip();
        int[] cps = body.codePoints().toArray();
        String preview = cps.length > max ? new String(cps, 0, max) + "…" : body;
        return "> " + preview.replace("\n", "\n> ");
    }
}
