package com.acttub.actingapi.integration.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.junit.jupiter.api.Test;

class AiGatewayTest {

    private final List<Duration> waits = new ArrayList<>();
    private final AiGateway gateway = new AiGateway(waits::add);

    @Test
    void openAiDefaultCallWaitsOneTwoFourSecondsAndGivesEachTryTwoMinutes() {
        assertThat(AiCallKind.OPENAI_DEFAULT.waits())
                .containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4));
        assertThat(AiCallKind.OPENAI_DEFAULT.attemptTimeout()).isEqualTo(Duration.ofSeconds(120));
    }

    @Test
    void anAnswerThatIsNotBusyComesBackWithoutWaiting() throws IOException {
        Provider provider = new Provider("답");

        String answer = gateway.call(AiCallKind.OPENAI_DEFAULT, provider::next, "붐빔"::equals);

        assertThat(answer).isEqualTo("답");
        assertThat(provider.asked).isEqualTo(1);
        assertThat(waits).isEmpty();
    }

    @Test
    void busyAnswersAreAskedAgainAfterEachWaitInOrder() throws IOException {
        Provider provider = new Provider("붐빔", "붐빔", "붐빔", "답");

        String answer = gateway.call(AiCallKind.OPENAI_DEFAULT, provider::next, "붐빔"::equals);

        assertThat(answer).isEqualTo("답");
        assertThat(provider.asked).isEqualTo(4);
        assertThat(waits).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4));
    }

    @Test
    void theLastTrysBusyAnswerIsHandedBackInsteadOfAFifthTry() throws IOException {
        Provider provider = new Provider("붐빔", "붐빔", "붐빔", "붐빔", "답");

        String answer = gateway.call(AiCallKind.OPENAI_DEFAULT, provider::next, "붐빔"::equals);

        assertThat(answer).isEqualTo("붐빔");
        assertThat(provider.asked).isEqualTo(4);
        assertThat(waits).hasSize(3);
    }

    @Test
    void lostConnectionsAreAskedAgainAndTheAnswerAfterThemComesBack() throws IOException {
        Provider provider = new Provider(new IOException("끊김"), "답");

        String answer = gateway.call(AiCallKind.OPENAI_DEFAULT, provider::next, "붐빔"::equals);

        assertThat(answer).isEqualTo("답");
        assertThat(waits).containsExactly(Duration.ofSeconds(1));
    }

    @Test
    void theLastTrysLostConnectionIsThrown() {
        Provider provider = new Provider(
                new IOException("1"), new IOException("2"), new IOException("3"), new IOException("4"), "답");

        assertThatThrownBy(() -> gateway.call(AiCallKind.OPENAI_DEFAULT, provider::next, "붐빔"::equals))
                .isInstanceOf(IOException.class)
                .hasMessage("4");
        assertThat(provider.asked).isEqualTo(4);
    }

    @Test
    void otherFailuresAreNotAskedAgain() {
        Provider provider = new Provider(new IllegalStateException("깨진 답"), "답");

        assertThatThrownBy(() -> gateway.call(AiCallKind.OPENAI_DEFAULT, provider::next, "붐빔"::equals))
                .isInstanceOf(IllegalStateException.class);
        assertThat(provider.asked).isEqualTo(1);
        assertThat(waits).isEmpty();
    }

    @Test
    void realWaitSleepsAndAnInterruptEndsTheCall() {
        long started = System.nanoTime();
        AiGateway.Sleeper.real().sleep(Duration.ofMillis(10));
        assertThat(System.nanoTime() - started).isGreaterThanOrEqualTo(Duration.ofMillis(10).toNanos());

        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> new AiGateway().call(
                    AiCallKind.OPENAI_DEFAULT, new Provider("붐빔", "답")::next, "붐빔"::equals))
                    .isInstanceOf(IllegalStateException.class)
                    .hasCauseInstanceOf(InterruptedException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private static final class Provider {
        private final Deque<Object> results = new ArrayDeque<>();
        private int asked;

        Provider(Object... results) {
            this.results.addAll(List.of(results));
        }

        String next() throws IOException {
            asked++;
            Object result = results.removeFirst();
            if (result instanceof IOException lost) {
                throw lost;
            }
            if (result instanceof RuntimeException broken) {
                throw broken;
            }
            return (String) result;
        }
    }
}
