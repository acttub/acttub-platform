package com.acttub.actingapi.reading.reading.app.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.acttub.actingapi.platform.schema.ScriptImportFailure;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.CanonicalJson;
import com.acttub.actingapi.reading.reading.domain.script.ScriptSplit;
import com.acttub.actingapi.reading.reading.domain.script.ScriptSplitRules;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

/** 나누기 자리와 시간(reading.script 「나누기 작업」) — 한 사람은 한 번에 하나를 나누고, 다른 사람은 그동안에도 나눈다. */
@Timeout(20)
class ScriptImportServiceTest {
    private final ScriptImportRepository imports = mock(ScriptImportRepository.class);
    private final ScriptImportService service = new ScriptImportService(imports, null, new CanonicalJson(new ObjectMapper()),
            Clock.systemUTC(), ScriptPlan.UNLIMITED, new RecordingFailureReporter());

    @Test
    @DisplayName("reading.script: 앞 요청이 자리를 쥔 동안 같은 사람의 다음 요청은 기다리고, 자리를 못 얻으면 429 script_upload_busy 다. 다른 사람은 기다리지 않는다")
    void onePersonSplitsOneScriptAtATime() throws Exception {
        UUID user = UUID.randomUUID();
        CountDownLatch splitting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(imports.consent(user)).thenAnswer(call -> {
            splitting.countDown();
            release.await(10, TimeUnit.SECONDS);
            return "revoked";
        });
        CompletableFuture<Throwable> first = CompletableFuture.supplyAsync(() -> refused(user));
        assertThat(splitting.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(refused(UUID.randomUUID())).as("다른 사람은 바로 답을 받는다").hasMessage("script_split_consent_required");
        CompletableFuture<Throwable> second = new CompletableFuture<>();
        Thread waiting = Thread.ofPlatform().start(() -> second.complete(refused(user)));
        waiting.interrupt();
        assertThat(second.get(5, TimeUnit.SECONDS)).isInstanceOfSatisfying(ApiException.class,
                busy -> assertThat(busy.status()).isEqualTo(429)).hasMessage("script_upload_busy");

        release.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS)).hasMessage("script_split_consent_required");
    }

    @Test
    @DisplayName("reading.script: 나누기가 시간 상한을 넘으면 멈추고 failed 로 끝낸다. 시작한 요청에 적고 원인을 보고하며, 자리는 바로 돌아온다")
    void aSplitThatTakesTooLongFails() {
        UUID user = UUID.randomUUID();
        UUID started = UUID.randomUUID();
        when(imports.consent(user)).thenReturn("granted");
        when(imports.start(any(), any(), any(), any(), any(), any()))
                .thenReturn(new ScriptImportRepository.Requested(started, null, ScriptImportRepository.Outcome.ACCEPTED));
        when(imports.finish(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new ScriptImportRepository.Requested(started, null, ScriptImportRepository.Outcome.ACCEPTED));
        RecordingFailureReporter failures = new RecordingFailureReporter();
        ScriptImportService hurried = new ScriptImportService(imports, null, new CanonicalJson(new ObjectMapper()), Clock.systemUTC(),
                ScriptPlan.UNLIMITED, failures, Duration.ofNanos(1));
        String script = "철수: 안녕\n영희: 그래\n".repeat(3_000);

        for (int again = 0; again < 5; again++) {
            hurried.request(user, false, UUID.randomUUID(), new ScriptImportService.Submission("제목", script, "paste", false, false, null));
        }

        ArgumentCaptor<ScriptSplit.Result> split = ArgumentCaptor.forClass(ScriptSplit.Result.class);
        verify(imports, times(5)).finish(any(), any(), eq(started), any(), any(), split.capture(),
                any(), any());
        assertThat(split.getAllValues()).containsOnly(new ScriptSplit.Result(null, ScriptImportFailure.FAILED));
        assertThat(failures.reports()).hasSize(5);
    }

    @Test
    @DisplayName("reading.script: 한 줄이 한도를 넘는 글은 422 script_too_long 이고 나누기를 시작하지 않는다")
    void aLineOverTheLimitIsRefused() {
        UUID user = UUID.randomUUID();
        when(imports.consent(user)).thenReturn("granted");
        String longest = "철수: 안녕\n" + "가".repeat(ScriptSplitRules.LINE_MAX + 1);

        assertThat(catchThrowable(() -> service.request(user, false, UUID.randomUUID(),
                new ScriptImportService.Submission("제목", longest, "paste", false, false, null))))
                .isInstanceOfSatisfying(ApiException.class, refused -> assertThat(refused.status()).isEqualTo(422)).hasMessage("script_too_long");
        verify(imports, never()).start(any(), any(), any(), any(), any(), any());
        assertThat(ScriptSplitRules.lineTooLong(longest.substring(0, longest.length() - 1))).isFalse();
    }

    private Throwable refused(UUID user) {
        return catchThrowable(() -> service.request(user, false, UUID.randomUUID(),
                new ScriptImportService.Submission("제목", "철수: 안녕", "paste", false, false, null)));
    }
}
