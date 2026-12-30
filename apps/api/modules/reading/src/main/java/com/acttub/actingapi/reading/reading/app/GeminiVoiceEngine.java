package com.acttub.actingapi.reading.reading.app;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Google Gemini TTS 엔진. S3 Pro 키가 없는 서버가 쓴다(cloud-voice.md 「엔진과 단계」). 단계가 하나뿐이라 목적·마감 시각을 보지
 * 않고, 소리 크기를 맞추지 않는다.
 */
public final class GeminiVoiceEngine implements VoiceEngine {
    public static final String ID = "gemini";
    /** 자리 → Gemini 목소리. apps/api/scripts/voice-samples/make_gemini_samples.mjs 가 이 표를 읽어 샘플을 만든다. */
    static final Map<String, String> VOICES;
    static {
        Map<String, String> voices = new LinkedHashMap<>();
        voices.put("M1", "Charon"); voices.put("M2", "Puck"); voices.put("M3", "Orus");
        voices.put("M4", "Fenrir"); voices.put("M5", "Enceladus"); voices.put("F1", "Kore");
        voices.put("F2", "Aoede"); voices.put("F3", "Leda"); voices.put("F4", "Zephyr"); voices.put("F5", "Callirrhoe");
        VOICES = Map.copyOf(voices);
    }

    private final VoiceSynthesizer synthesizer;
    private final String model;
    private final boolean keyed;

    /** @param apiKey 설정됐는지만 본다 — 키는 Gemini 클라이언트가 갖는다 */
    public GeminiVoiceEngine(VoiceSynthesizer synthesizer, String model, String apiKey) {
        this.synthesizer = synthesizer;
        this.model = model;
        this.keyed = apiKey != null && !apiKey.isBlank();
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public String voice(String preset) {
        return preset == null ? null : VOICES.get(preset);
    }

    @Override
    public boolean configured() {
        return model != null && !model.isBlank() && keyed;
    }

    /** 긴 줄은 문장 단위로 나눠 동시에 만들고 하나의 WAV로 잇는다. */
    @Override
    public Voiced synthesize(String text, String voice, Purpose purpose, Instant deadline) {
        return new Voiced(WavPcm.join(VoiceChunks.each(text, part -> synthesizer.synthesizePcm(part, voice), pcm -> true)), ID, true);
    }
}
