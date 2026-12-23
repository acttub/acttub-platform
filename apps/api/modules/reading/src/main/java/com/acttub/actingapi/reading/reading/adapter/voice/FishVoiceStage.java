package com.acttub.actingapi.reading.reading.adapter.voice;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;

import com.acttub.actingapi.reading.reading.app.VoiceStage;
import tools.jackson.databind.ObjectMapper;

/**
 * Fish Audio 공식 무료 단계({@code s3-pro-free}, cloud-voice.md 「엔진과 단계」). 모델은 머리 {@code model} 로 고른다. 보내는 것은
 * 문장 하나와 목소리 id({@code reference_id}) 뿐이다.
 */
public final class FishVoiceStage implements VoiceStage {
    static final URI BASE = URI.create("https://api.fish.audio");
    /** 서버에서 동시에 보내는 상한. 다 차 있으면 그 조각은 이 단계를 닫지 않고 건너뛴다. */
    static final int MAX_IN_FLIGHT = 5;

    private final URI endpoint;
    private final String key;
    private final ObjectMapper json;
    private final SpeechCall call;

    public FishVoiceStage(String key, ObjectMapper json, SpeechCall call) {
        this(BASE, key, json, call);
    }

    FishVoiceStage(URI base, String key, ObjectMapper json, SpeechCall call) {
        this.endpoint = base.resolve("/v1/tts");
        this.key = key;
        this.json = json;
        this.call = call;
    }

    @Override
    public String name() {
        return "fish_free";
    }

    @Override
    public boolean paid() {
        return false;
    }

    @Override
    public int maxInFlight() {
        return MAX_IN_FLIGHT;
    }

    @Override
    public byte[] synthesize(String text, String voice, Duration timeout) {
        byte[] body = json.writeValueAsBytes(json.createObjectNode()
                .put("text", text).put("reference_id", voice).put("format", "mp3"));
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .header("Authorization", "Bearer " + key)
                .header("model", "s3-pro-free")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        return call.pcm(name(), request, timeout);
    }
}
