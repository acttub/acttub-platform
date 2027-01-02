package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.time.Clock;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** 키 하나가 두 단계를 연다. 키가 없으면 고품질 목소리를 쓰지 않는다(cloud-voice.md 「엔진과 단계」). */
class VoiceEngineConfigurationTest {
    private final ReadingConfiguration configuration = new ReadingConfiguration();
    private final ObjectMapper json = new ObjectMapper();
    private final SpeechCall call = new SpeechCall(HttpClient.newHttpClient(), Clock.systemUTC(), mp3 -> mp3);

    @Test
    void theKeyOpensTheStagesInTheSpecOrder() {
        assertThat(describe(ReadingConfiguration.voiceStages("or-key", json, call)))
                .containsExactly("openrouter_free/free", "openrouter_paid/paid");
    }

    @Test
    void withoutTheKeyTheVoiceIsUnavailable() {
        assertThat(engine("").configured()).isFalse();
        assertThat(engine(" ").configured()).isFalse();
        assertThat(engine("or-key").configured()).isTrue();
    }

    private VoiceEngine engine(String key) {
        return configuration.voiceEngine(key, json, Clock.systemUTC());
    }

    private static List<String> describe(List<VoiceStage> stages) {
        return stages.stream().map(stage -> stage.name() + "/" + (stage.paid() ? "paid" : "free")).toList();
    }
}
