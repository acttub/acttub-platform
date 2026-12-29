package com.acttub.actingapi.reading.reading.adapter.gen;

import com.acttub.actingapi.integration.observation.GeminiUsage;
import com.acttub.actingapi.reading.reading.app.script.ScriptCocreateModel;
import com.google.genai.Client;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.HttpOptions;
import java.time.Duration;

/**
 * 찍을 대사 같이 만들기의 Gemini 연결(SOMA-721). JSON 답만 받는다(responseMimeType). 인계본과 같은 온도 1.0 이다.
 *
 * <p>코칭 키 클라이언트(@Primary, GEMINI_COACH_API_KEY → GEMINI_API_KEY)를 쓴다 — 새 비밀 값이 없다. 막혔거나(안전 필터)
 * 답이 비면 예외로 던져 서비스가 다른 조건으로 한 번 더 만든다.
 */
public class GeminiScriptCocreateModel implements ScriptCocreateModel {
    /**
     * 부르기 한 번의 시한. 라이브러리는 시한을 주지 않으면 끝없이 기다린다. 대본 하나를 만드는 데 많아야 네 번 부르므로, 멈춘 것으로
     * 보고 같은 요청을 다시 받아 주는 때({@code ScriptCocreateService.STALE})보다 먼저 모두 끝난다.
     */
    static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final Client client;
    private final String model;

    public GeminiScriptCocreateModel(Client client, String model) {
        this.client = client;
        this.model = model;
    }

    @Override
    public Reply generate(String prompt, int maxOutputTokens) {
        GenerateContentConfig config = GenerateContentConfig.builder()
                .responseMimeType("application/json")
                .temperature(1.0f)
                .maxOutputTokens(maxOutputTokens)
                .httpOptions(HttpOptions.builder().timeout((int) TIMEOUT.toMillis()).build())
                .build();
        GenerateContentResponse response = client.models.generateContent(model, prompt, config);
        String text = response.text();
        if (text == null || text.isBlank()) {
            throw new IllegalStateException("sample script model returned no text: "
                    + response.promptFeedback().flatMap(feedback -> feedback.blockReason()).map(Object::toString).orElse("empty"));
        }
        return new Reply(text, model, GeminiUsage.tokens(response));
    }
}
