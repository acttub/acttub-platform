package com.acttub.actingapi.platform.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.support.RecordingLlmTelemetry;
import org.junit.jupiter.api.Test;

class LlmRecorderTest {
    private static final UUID SESSION = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final LlmPrompt PROMPT = new LlmPrompt("line-note", "틀");

    private final RecordingLlmTelemetry telemetry = new RecordingLlmTelemetry();
    private final LlmRecorder recorder = new LlmRecorder(telemetry);

    private static LlmRecorder.Request request() {
        return new LlmRecorder.Request(LlmStep.LINE_NOTE, SESSION, USER, "asked", "입력", PROMPT, Map.of("part", "a"));
    }

    @Test
    void anAnsweredCallIsRecordedOnceAndReturned() {
        String answer = recorder.call(request(), () -> "답", text -> new LlmRecorder.Result("answered", text + "!", LlmTokens.of(3, 2, 5)));

        assertThat(answer).isEqualTo("답");
        assertThat(telemetry.calls()).singleElement().satisfies(call -> {
            assertThat(call.step()).isEqualTo(LlmStep.LINE_NOTE);
            assertThat(call.practiceSessionId()).isEqualTo(SESSION);
            assertThat(call.userId()).isEqualTo(USER);
            assertThat(call.model()).isEqualTo("answered");
            assertThat(call.input()).isEqualTo("입력");
            assertThat(call.output()).isEqualTo("답!");
            assertThat(call.tokens().total()).isEqualTo(5);
            assertThat(call.prompt()).isEqualTo(PROMPT);
            assertThat(call.metadata()).isEqualTo(Map.of("part", "a"));
            assertThat(call.failed()).isFalse();
        });
    }

    @Test
    void aFailedCallIsRecordedByKindOnlyAndThrownAgain() {
        var failure = new IllegalStateException("비밀이 들어 있을 수 있는 글");

        assertThatThrownBy(() -> recorder.call(request(), () -> { throw failure; }, text -> null)).isSameAs(failure);

        assertThat(telemetry.calls()).singleElement().satisfies(call -> {
            assertThat(call.model()).isEqualTo("asked");
            assertThat(call.output()).isEmpty();
            assertThat(call.tokens().isUnknown()).isTrue();
            assertThat(call.errorMessage()).isEqualTo("IllegalStateException");
        });
    }

    @Test
    void anUnusableAnswerKeepsItsTokens() {
        recorder.call(request(), () -> "깨진 답", text -> new LlmRecorder.Result("answered", text, LlmTokens.of(3, 2, 5), "unparsed"));

        assertThat(telemetry.calls()).singleElement().satisfies(call -> {
            assertThat(call.errorMessage()).isEqualTo("unparsed");
            assertThat(call.tokens().total()).isEqualTo(5);
        });
    }
}
