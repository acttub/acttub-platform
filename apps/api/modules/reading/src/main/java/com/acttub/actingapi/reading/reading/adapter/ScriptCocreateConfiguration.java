package com.acttub.actingapi.reading.reading.adapter;

import java.time.Clock;
import java.util.concurrent.ThreadLocalRandom;

import com.acttub.actingapi.platform.observability.LlmTelemetry;
import com.acttub.actingapi.reading.reading.adapter.gen.GeminiScriptCocreateModel;
import com.acttub.actingapi.reading.reading.app.script.ScriptCocreateModel;
import com.acttub.actingapi.reading.reading.app.script.ScriptCocreateRepository;
import com.acttub.actingapi.reading.reading.app.script.ScriptCocreateService;
import com.acttub.actingapi.reading.reading.app.script.ScriptPlan;
import com.acttub.actingapi.reading.reading.app.script.ScriptService;
import tools.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 찍을 대사 같이 만들기 (SOMA-721, {@code /v2/sample-scripts}). 늘 켜져 있다 — 새 비밀 값 없이 코칭 키 클라이언트(@Primary)를
 * 쓰므로 기동 조건이 그대로다. 모델은 {@code ACTTUB_SAMPLE_SCRIPT_MODEL}, 비면 인계본에서 검증한 {@code gemini-4-argon}.
 */
@Configuration(proxyBeanMethods = false)
public class ScriptCocreateConfiguration {

    @Bean
    ScriptCocreateModel scriptCocreateModel(
            Client client,
            @Value("${ACTTUB_SAMPLE_SCRIPT_MODEL:gemini-4-argon}") String model) {
        return new GeminiScriptCocreateModel(client, model);
    }

    /** 하루 한도의 무료 판정은 리딩 대본 한도와 같은 결제 판정(ScriptPlan)이다. 그 빈이 없는 조립에서는 모두 Pro 한도다. */
    @Bean
    ScriptCocreateService scriptCocreateService(
            ScriptCocreateRepository cocreations, ScriptCocreateModel model, ScriptService scripts, ObjectMapper mapper,
            LlmTelemetry telemetry, Clock clock, ObjectProvider<ScriptPlan> plan) {
        return new ScriptCocreateService(cocreations, model, scripts, mapper, telemetry, clock,
                bound -> ThreadLocalRandom.current().nextInt(bound), plan.getIfAvailable(() -> ScriptPlan.UNLIMITED));
    }
}
