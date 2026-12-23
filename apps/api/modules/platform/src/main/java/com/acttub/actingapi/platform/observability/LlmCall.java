package com.acttub.actingapi.platform.observability;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 끝난 모델 호출 하나. 성공이든 실패든 같은 모양으로 남긴다.
 *
 * <p><b>{@code practiceSessionId} 가 묶는 열쇠다.</b> 이 값 하나로 관찰·받아쓰기·코치
 * 턴·노트·기억 추출이 한 기록에 모인다. 워커에서 도는 것과 요청에서 도는 것이 며칠
 * 떨어져 있어도 같은 곳에 붙는다 — 그래서 호출 맥락을 코드로 실어 나를 필요가 없다.
 *
 * <p>입력·출력은 <b>원문 그대로</b> 담는다. 관측 서버는 바깥 수탁사(Langfuse Cloud)라 배우의 말이
 * 밖으로 나간다. 그래도 줄이지 않는 까닭은 운영 기록으로 코치·노트·대본 나누기를 재현해 고치는 것이
 * 이 기록의 쓸모이기 때문이다. 프로필 이름만 가린다({@link ActorNameRedaction}). 보내는 것과 보관 기간은
 * 개인정보 처리방침이 적고, 28일이 지난 기록은 {@link LangfuseRetentionScheduler} 가 지운다. 처리방침이 원문 기록을 적지 않은
 * 기능({@link LlmFeature#recordsContent()})은 부르는 쪽이 무엇을 담든 구현이 입력·출력·회원 번호를 버리고 계량만 보낸다.
 * {@code userId} 는 그때도 Pro 여부를 묻는 데 쓴다.
 */
public record LlmCall(
        LlmStep step,
        UUID practiceSessionId,
        UUID userId,
        String model,
        String input,
        String output,
        LlmTokens tokens,
        Instant startedAt,
        Duration took,
        /** 실패 종류만 담는다. 예외 메시지는 인증값을 포함할 수 있다. 성공이면 null. */
        String errorMessage,
        /** 코치 세션·응답 번호·막힘 갈래처럼 걸러 볼 때 쓰는 것들. */
        Map<String, String> metadata,
        /** 이 호출이 쓴 정적 프롬프트 템플릿. 모르면 null 이고, 그러면 버전 연결을 하지 않는다. */
        LlmPrompt prompt,
        /** 제공자가 응답으로 알려 준 비용(달러). 모르면 null 이고, 그러면 Langfuse 가 등록된 단가로 계산한다. */
        Double cost) {

    public LlmCall {
        Objects.requireNonNull(step, "step");
        Objects.requireNonNull(startedAt, "startedAt");
        Objects.requireNonNull(took, "took");
        tokens = tokens == null ? LlmTokens.unknown() : tokens;
        input = input == null ? "" : input;
        output = output == null ? "" : output;
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    /** 프롬프트를 모르는 호출. 호출부가 프롬프트를 실을 때는 {@link #withPrompt} 로 붙인다. */
    public LlmCall(LlmStep step, UUID practiceSessionId, UUID userId, String model, String input,
            String output, LlmTokens tokens, Instant startedAt, Duration took, String errorMessage,
            Map<String, String> metadata) {
        this(step, practiceSessionId, userId, model, input, output, tokens, startedAt, took, errorMessage,
                metadata, null, null);
    }

    public LlmCall withPrompt(LlmPrompt value) {
        return new LlmCall(step, practiceSessionId, userId, model, input, output, tokens, startedAt, took,
                errorMessage, metadata, value, cost);
    }

    public LlmCall withCost(Double value) {
        return new LlmCall(step, practiceSessionId, userId, model, input, output, tokens, startedAt, took,
                errorMessage, metadata, prompt, value);
    }

    public boolean failed() {
        return errorMessage != null;
    }

    /** 값이 있는 것만 담는 metadata 조립기 — 빈 칸이 속성으로 나가지 않게 한다. */
    public static Map<String, String> metadata(String... keyValues) {
        if (keyValues.length % 2 != 0) {
            throw new IllegalArgumentException("키와 값이 짝을 이루어야 한다");
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (int index = 0; index < keyValues.length; index += 2) {
            String value = keyValues[index + 1];
            if (value != null && !value.isBlank()) {
                values.put(keyValues[index], value);
            }
        }
        return values;
    }
}
