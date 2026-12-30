package com.acttub.actingapi.platform.observability;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 모델을 한 번 부르고 그 호출을 {@link LlmTelemetry} 에 남긴다. 시간을 재고, 성공과 실패를 같은 모양으로 적고, 실패는 종류만 적은 뒤
 * 다시 던진다. 여러 호출을 한 건으로 묶는 기록(코치 턴)은 부르는 쪽이 직접 만든다.
 */
public final class LlmRecorder {
    private final LlmTelemetry telemetry;

    public LlmRecorder(LlmTelemetry telemetry) {
        this.telemetry = telemetry;
    }

    /**
     * 부르기 전에 아는 것.
     *
     * @param model 답이 와야 알 수 있으면 빈 문자열. 실패한 기록에는 이 값이 남는다
     * @param prompt 정적 프롬프트 틀. 모르면 null
     */
    public record Request(LlmStep step, UUID practiceSessionId, UUID userId, String model, String input, LlmPrompt prompt,
            Map<String, String> metadata) { }

    /**
     * 답에서 읽은 것.
     *
     * @param error 답은 왔지만 쓸 수 없으면 그 까닭. 쓸 수 있으면 null
     */
    public record Result(String model, String output, LlmTokens tokens, String error) {
        public Result(String model, String output, LlmTokens tokens) {
            this(model, output, tokens, null);
        }
    }

    public <T> T call(Request request, Supplier<T> run, Function<T, Result> result) {
        Instant startedAt = Instant.now();
        long start = System.nanoTime();
        T answer;
        Result read;
        try {
            answer = run.get();
            read = result.apply(answer);
        } catch (RuntimeException failure) {
            record(request, new Result(request.model(), "", LlmTokens.unknown(), failure.getClass().getSimpleName()), startedAt, start);
            throw failure;
        }
        record(request, read, startedAt, start);
        return answer;
    }

    private void record(Request request, Result result, Instant startedAt, long start) {
        telemetry.record(new LlmCall(request.step(), request.practiceSessionId(), request.userId(), result.model(), request.input(),
                result.output(), result.tokens(), startedAt, Duration.ofNanos(System.nanoTime() - start), result.error(),
                request.metadata(), request.prompt(), null));
    }
}
