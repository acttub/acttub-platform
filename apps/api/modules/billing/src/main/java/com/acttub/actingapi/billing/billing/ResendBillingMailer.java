package com.acttub.actingapi.billing.billing;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import com.acttub.actingapi.platform.http.RestClients;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Resend 로 구독 메일을 보낸다(SOMA-961). 결제 요청을 붙잡지 않도록 따로 된 스레드 하나에서 보내고, 실패는 로그 한 줄만 남긴다
 * (받는 주소·키는 싣지 않는다). 같은 주문의 같은 메일은 {@code Idempotency-Key} 로 한 번만 나간다.
 */
class ResendBillingMailer implements BillingMailer {
    private static final Logger LOG = LoggerFactory.getLogger(ResendBillingMailer.class);
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();
    static final String BASE_URL = "https://api.resend.com";

    private final String apiKey;
    private final String from;
    private final RestClient http;
    private final Executor executor;

    public ResendBillingMailer(String apiKey, String from) {
        this(apiKey, from, client(BASE_URL), Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "billing-mail");
            thread.setDaemon(true);
            return thread;
        }));
    }

    /** 테스트가 가짜 서버가 묶인 클라이언트와 바로 실행하는 실행기를 끼운다. */
    ResendBillingMailer(String apiKey, String from, RestClient http, Executor executor) {
        this.apiKey = apiKey;
        this.from = from;
        this.http = http;
        this.executor = executor;
    }

    @Override
    public void paymentDone(PaidMail mail) {
        queue(mail.to(), mail.orderId(), mail.first() ? "first" : "renewal", "billing-mail/" + mail.orderId(),
                () -> SubscriptionMailTemplate.render(mail));
    }

    @Override
    public void paymentFailed(FailedMail mail) {
        queue(mail.to(), mail.orderId(), "failed", "billing-mail/failed/" + mail.orderId(), () -> SubscriptionMailTemplate.render(mail));
    }

    private void queue(String to, String orderId, String kind, String idempotencyKey, Supplier<SubscriptionMailTemplate.Rendered> template) {
        try {
            executor.execute(() -> send(to, orderId, kind, idempotencyKey, template));
        } catch (RuntimeException e) {
            LOG.warn("billing_mail_queue_failed order={} kind={}", orderId, kind);
        }
    }

    private void send(String to, String orderId, String kind, String idempotencyKey, Supplier<SubscriptionMailTemplate.Rendered> template) {
        try {
            SubscriptionMailTemplate.Rendered rendered = template.get();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("from", from);
            body.put("to", List.of(to));
            body.put("subject", rendered.subject());
            body.put("html", rendered.html());
            body.put("text", rendered.text());
            body.put("reply_to", "acttub0527@gmail.com");
            int status = http.post()
                    .uri("/emails")
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Idempotency-Key", idempotencyKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8))
                    .exchange((request, response) -> response.getStatusCode().value());
            if (status / 100 == 2) {
                LOG.info("billing_mail_sent order={} kind={}", orderId, kind);
            } else {
                LOG.warn("billing_mail_rejected order={} kind={} status={}", orderId, kind, status);
            }
        } catch (Exception e) {
            LOG.warn("billing_mail_failed order={} kind={} error={}", orderId, kind, e.getClass().getSimpleName());
        }
    }

    private static RestClient client(String baseUrl) {
        return RestClients.builder(Duration.ofSeconds(5), Duration.ofSeconds(10)).baseUrl(baseUrl).build();
    }
}
