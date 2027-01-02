package com.acttub.actingapi.reading.reading;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;

import tools.jackson.databind.ObjectMapper;

/**
 * OpenRouter 로 부르는 Fish Audio S3 Pro 의 단계 하나(cloud-voice.md 「엔진과 단계」의 표). 무료({@code fish-audio/s3-pro:free})와
 * 유료({@code fish-audio/s3-pro}) 두 단계가 같은 키·같은 주소를 쓰고 모델만 다르다. 보내는 것은 문장 하나와 Fish 목소리 id 뿐이다.
 */
class VoiceStage {
    static final URI BASE = URI.create("https://openrouter.ai");

    private final String name;
    private final String model;
    private final boolean paid;
    private final URI endpoint;
    private final String key;
    private final ObjectMapper json;
    private final SpeechCall call;

    static VoiceStage free(String key, ObjectMapper json, SpeechCall call) {
        return new VoiceStage(BASE, "openrouter_free", "fish-audio/s3-pro:free", false, key, json, call);
    }

    static VoiceStage paid(String key, ObjectMapper json, SpeechCall call) {
        return new VoiceStage(BASE, "openrouter_paid", "fish-audio/s3-pro", true, key, json, call);
    }

    VoiceStage(URI base, String name, String model, boolean paid, String key, ObjectMapper json, SpeechCall call) {
        this.name = name;
        this.model = model;
        this.paid = paid;
        this.endpoint = base.resolve("/api/v1/audio/speech");
        this.key = key;
        this.json = json;
        this.call = call;
    }

    /** {@code reading_voice_cache.stage} 에 적는 이름. */
    String name() {
        return name;
    }

    /** OpenRouter 에 보내는 모델 이름. 계량 기록에도 이 이름을 적는다. */
    String model() {
        return model;
    }

    /** 유료 단계는 지금 들을 줄에만 쓴다. */
    boolean paid() {
        return paid;
    }

    /**
     * 조각 하나를 만든다.
     *
     * @param voice Fish 목소리 id
     * @param timeout 응답 몸통까지 받는 시간 제한
     * @return 24kHz·16bit·mono PCM
     * @throws SpeechCall.Failure 단계가 만들지 못했다
     */
    byte[] synthesize(String text, String voice, Duration timeout) {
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
