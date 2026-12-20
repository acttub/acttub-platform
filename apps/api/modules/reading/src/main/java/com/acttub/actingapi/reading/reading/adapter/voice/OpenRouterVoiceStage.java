package com.acttub.actingapi.reading.reading.adapter.voice;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;

import com.acttub.actingapi.reading.reading.app.VoiceStage;
import tools.jackson.databind.ObjectMapper;

/**
 * OpenRouter 의 Fish Audio S3 Pro 단계(cloud-voice.md 「엔진과 단계」). 무료({@code fish-audio/s3-pro:free})와 유료
 * ({@code fish-audio/s3-pro}) 두 단계가 같은 키·같은 주소를 쓰고 모델만 다르다. 보내는 것은 문장 하나와 Fish 목소리 id 뿐이다.
 */
public final class OpenRouterVoiceStage implements VoiceStage {
    static final URI BASE = URI.create("https://openrouter.ai");

    private final String name;
    private final String model;
    private final boolean paid;
    private final URI endpoint;
    private final String key;
    private final ObjectMapper json;
    private final SpeechCall call;

    public static OpenRouterVoiceStage free(String key, ObjectMapper json, SpeechCall call) {
        return new OpenRouterVoiceStage(BASE, "openrouter_free", "fish-audio/s3-pro:free", false, key, json, call);
    }

    public static OpenRouterVoiceStage paid(String key, ObjectMapper json, SpeechCall call) {
        return new OpenRouterVoiceStage(BASE, "openrouter_paid", "fish-audio/s3-pro", true, key, json, call);
    }

    OpenRouterVoiceStage(URI base, String name, String model, boolean paid, String key, ObjectMapper json, SpeechCall call) {
        this.name = name;
        this.model = model;
        this.paid = paid;
        this.endpoint = base.resolve("/api/v1/audio/speech");
        this.key = key;
        this.json = json;
        this.call = call;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public boolean paid() {
        return paid;
    }

    @Override
    public int maxInFlight() {
        return 0;
    }

    @Override
    public byte[] synthesize(String text, String voice, Duration timeout) {
        byte[] body = json.writeValueAsBytes(json.createObjectNode()
                .put("model", model).put("input", text).put("voice", voice).put("response_format", "mp3"));
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        return call.pcm(name, request, timeout);
    }
}
