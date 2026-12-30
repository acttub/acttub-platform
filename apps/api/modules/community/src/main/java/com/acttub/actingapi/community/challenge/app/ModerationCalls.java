package com.acttub.actingapi.community.challenge.app;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import com.acttub.actingapi.platform.observability.LlmCall;
import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.observability.LlmTelemetry;
import com.acttub.actingapi.platform.observability.LlmTokens;

/**
 * 참여작 검사 모델 한 번을 부르고 계량 기록을 남긴다(SOMA-1331). 검사 워커와 얼굴 검사 보충이 같이 쓴다. 처리방침이 이 기능의
 * 원문 기록을 적지 않아 입력·출력은 싣지 않는다. 검사 작업에 올린 사람 id 가 없어 Pro 여부도 달리지 않는다. 실패는 종류만 싣고
 * 다시 던진다.
 */
final class ModerationCalls {
    private ModerationCalls() {
    }

    static EntryModerationModel.Output judge(EntryModerationModel model, LlmTelemetry telemetry,
            EntryModerationModel.Video video, String instruction, String material) {
        Instant started = Instant.now();
        long start = System.nanoTime();
        try {
            EntryModerationModel.Output output = model.judge(video, instruction, material);
            telemetry.record(new LlmCall(LlmStep.CHALLENGE_MODERATION, null, null, output.model(), "", "", output.tokens(),
                    started, Duration.ofNanos(System.nanoTime() - start), null, Map.of()));
            return output;
        } catch (RuntimeException failure) {
            telemetry.record(new LlmCall(LlmStep.CHALLENGE_MODERATION, null, null, "", "", "", LlmTokens.unknown(),
                    started, Duration.ofNanos(System.nanoTime() - start), failure.getClass().getSimpleName(), Map.of()));
            throw failure;
        }
    }
}
