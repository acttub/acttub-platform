package com.acttub.actingapi.reading.reading.adapter.gen;

import java.util.ArrayList;
import java.util.List;

import com.acttub.actingapi.integration.observation.GeminiUsage;
import com.acttub.actingapi.reading.reading.app.ActiChatModel;
import com.google.genai.Client;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.Part;
import com.google.genai.types.ThinkingConfig;

/**
 * 액티한테 질문하기의 Gemini 연결(SOMA-1423). 프롬프트와 자료는 systemInstruction, 대화는 user·model 차례로 싣는다.
 *
 * <p>코칭 키 클라이언트(@Primary, GEMINI_COACH_API_KEY → GEMINI_API_KEY)를 쓴다 — 새 비밀 값이 없다. 12/26 실험에서 생각 수준
 * HIGH 가 대본 있는 대화에 가장 좋아 gemini-3 계열이면 HIGH 를 건다(다른 모델은 생각 설정을 보내지 않는다). 막혔거나(안전 필터)
 * 답이 비면 예외로 던진다.
 */
public class GeminiActiChatModel implements ActiChatModel {

    /** 답 상한. 말풍선 셋과 보기만 쓰지만 생각 토큰이 함께 센다. */
    private static final int MAX_OUTPUT_TOKENS = 8192;
    private static final int TIMEOUT_MILLIS = 90_000;

    private final Client client;
    private final String model;

    public GeminiActiChatModel(Client client, String model) {
        this.client = client;
        this.model = model;
    }

    @Override
    public Reply reply(String instruction, List<Turn> turns) {
        GenerateContentResponse response = client.models.generateContent(model, contents(turns), config(instruction));
        String text = response.text();
        if (text == null || text.isBlank()) {
            throw new IllegalStateException("acti chat model returned no text: "
                    + response.promptFeedback().flatMap(feedback -> feedback.blockReason()).map(Object::toString).orElse("empty"));
        }
        return new Reply(text, model, GeminiUsage.tokens(response));
    }

    GenerateContentConfig config(String instruction) {
        GenerateContentConfig.Builder config = GenerateContentConfig.builder()
                .systemInstruction(Content.fromParts(Part.fromText(instruction)))
                .httpOptions(HttpOptions.builder().timeout(TIMEOUT_MILLIS).build())
                .maxOutputTokens(MAX_OUTPUT_TOKENS);
        if (model.startsWith("gemini-3")) {
            config.thinkingConfig(ThinkingConfig.builder().thinkingLevel("HIGH").build());
        }
        return config.build();
    }

    static List<Content> contents(List<Turn> turns) {
        List<Content> contents = new ArrayList<>();
        for (Turn turn : turns) {
            contents.add(Content.builder().role(turn.actor() ? "user" : "model").parts(Part.fromText(turn.text())).build());
        }
        return contents;
    }
}
