package com.acttub.actingapi.reading.reading.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.time.Clock;
import java.util.List;

import com.acttub.actingapi.reading.reading.adapter.voice.SpeechCall;
import com.acttub.actingapi.reading.reading.app.VoiceEngine;
import com.acttub.actingapi.reading.reading.app.VoiceStage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** 엔진은 키로 정한다 — S3 Pro 키가 하나라도 있으면 S3 Pro, 없으면 Gemini. 따로 켜는 스위치는 없다(cloud-voice.md 「엔진과 단계」). */
class VoiceEngineConfigurationTest {
    private final ReadingConfiguration configuration = new ReadingConfiguration();
    private final ObjectMapper json = new ObjectMapper();
    private final SpeechCall call = new SpeechCall(HttpClient.newHttpClient(), Clock.systemUTC(), mp3 -> mp3);

    @Test
    void stagesFollowTheSpecOrderAndKeylessStagesAreLeftOut() {
        assertThat(describe(ReadingConfiguration.s3ProStages("or-key", "fish-key", json, call)))
                .containsExactly("openrouter_free/free", "fish_free/free", "openrouter_paid/paid");
        assertThat(describe(ReadingConfiguration.s3ProStages("or-key", " ", json, call)))
                .containsExactly("openrouter_free/free", "openrouter_paid/paid");
        assertThat(describe(ReadingConfiguration.s3ProStages("", "fish-key", json, call))).containsExactly("fish_free/free");
        assertThat(ReadingConfiguration.s3ProStages("", "", json, call)).isEmpty();
    }

    @Test
    void anyS3ProKeyPicksS3ProAndNoneKeepsGemini() {
        assertThat(engine("", "").id()).isEqualTo("gemini");
        assertThat(engine("", "").model()).isEqualTo("gemini-tts");
        assertThat(engine("or-key", "").id()).isEqualTo("s3-pro");
        assertThat(engine("", "fish-key").id()).isEqualTo("s3-pro");
        assertThat(engine("or-key", "fish-key").model()).isEqualTo("fish-audio/s3-pro");
    }

    private VoiceEngine engine(String openRouterKey, String fishKey) {
        return configuration.voiceEngine(null, "gemini-tts", "tts-key", "", openRouterKey, fishKey, json, Clock.systemUTC());
    }

    private static List<String> describe(List<VoiceStage> stages) {
        return stages.stream().map(stage -> stage.name() + "/" + (stage.paid() ? "paid" : "free")).toList();
    }
}
