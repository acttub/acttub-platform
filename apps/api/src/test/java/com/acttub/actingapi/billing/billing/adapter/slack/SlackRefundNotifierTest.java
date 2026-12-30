package com.acttub.actingapi.billing.billing.adapter.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.acttub.actingapi.billing.billing.app.RefundNotifier.Refund;
import com.acttub.actingapi.integration.slack.SupportSlackChannel;
import com.acttub.actingapi.platform.http.RestClients;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class SlackRefundNotifierTest {
    private static final String HOOK = "https://hooks.slack.com/services/T/B/x";
    private static final String ORDER = "pro-first-0f8e3c1a2b4d4e6f8a9b0c1d2e3f4a5b";

    @Test
    void namesTheOrderAndAmountAsARefundWithoutMemberDetails() {
        String text = SlackRefundNotifier.message(new Refund(ORDER, 32500));
        assertThat(text).startsWith("*[결제 · 환불 대상]*").contains("토스 관리자에서 이 주문을 환불해 주세요")
                .contains("금액 32,500원").contains("주문 id `" + ORDER + "`");
        assertThat(text).doesNotContain("@");
    }

    @Test
    void confirmsDeliveryOnlyForA2xxOnTheSenderThread() throws Exception {
        RestClient.Builder builder = RestClients.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(HOOK)).andExpect(method(HttpMethod.POST))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(ORDER)))
                .andRespond(withSuccess());
        server.expect(requestTo(HOOK)).andRespond(withServerError());
        server.expect(requestTo(HOOK)).andRespond(withStatus(HttpStatus.FOUND));
        server.expect(requestTo(HOOK)).andRespond(withException(new IOException("connection reset")));
        ExecutorService sender = Executors.newSingleThreadExecutor(r -> new Thread(r, "slack-test"));
        CountDownLatch hold = new CountDownLatch(1);
        sender.execute(() -> {
            try {
                hold.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        List<String> delivered = new CopyOnWriteArrayList<>();
        SlackRefundNotifier notifier = new SlackRefundNotifier(new SupportSlackChannel(HOOK, builder, sender));

        try {
            for (String label : List.of("2xx", "5xx", "3xx", "network")) {
                notifier.refundNeeded(new Refund(ORDER, 3900), () -> delivered.add(label + "@" + Thread.currentThread().getName()));
            }
            assertThat(delivered).as("보내기 전에는 받았다고 하지 않는다").isEmpty();
        } finally {
            hold.countDown();
            sender.shutdown();
        }
        assertThat(sender.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        server.verify();
        assertThat(delivered).containsExactly("2xx@slack-test");
    }

    @Test
    void doesNotConfirmWithoutWebhookOrWhenTheSenderRejects() {
        AtomicInteger delivered = new AtomicInteger();
        try (ExecutorService sender = Executors.newSingleThreadExecutor()) {
            SupportSlackChannel off = new SupportSlackChannel("", RestClients.builder(), sender);
            new SlackRefundNotifier(off).refundNeeded(new Refund(ORDER, 3900), delivered::incrementAndGet);
            assertThat(off.enabled()).isFalse();
        }

        ExecutorService stopped = Executors.newSingleThreadExecutor();
        stopped.shutdown();
        new SlackRefundNotifier(new SupportSlackChannel(HOOK, RestClients.builder(), stopped))
                .refundNeeded(new Refund(ORDER, 3900), delivered::incrementAndGet);

        assertThat(delivered).hasValue(0);
    }
}
