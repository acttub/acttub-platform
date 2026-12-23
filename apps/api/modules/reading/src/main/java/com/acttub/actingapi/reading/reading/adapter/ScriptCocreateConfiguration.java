package com.acttub.actingapi.reading.reading.adapter;

import java.time.Clock;
import java.util.concurrent.ThreadLocalRandom;

import com.acttub.actingapi.reading.reading.adapter.gen.GeminiScriptCocreateModel;
import com.acttub.actingapi.reading.reading.app.ScriptCocreateModel;
import com.acttub.actingapi.reading.reading.app.ScriptCocreateRepository;
import com.acttub.actingapi.reading.reading.app.ScriptCocreateService;
import com.acttub.actingapi.reading.reading.app.ScriptPlan;
import com.acttub.actingapi.reading.reading.app.ScriptService;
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

    /**
     * 하루(24시간) 만들기 한도(SOMA-1210): 무료 한도가 걸리는 회원은 {@code SAMPLE_SCRIPT_FREE_DAILY_LIMIT}(기본 3), 그 밖은
     * {@code SAMPLE_SCRIPT_PRO_DAILY_LIMIT}(기본 20). 무료 판정은 리딩 대본 한도와 같은 결제 판정(ScriptPlan)이고, 그 빈이 없는
     * 조립에서는 모두 Pro 한도다.
     */
    @Bean
    ScriptCocreateService scriptCocreateService(
            ScriptCocreateRepository cocreations, ScriptCocreateModel model, ScriptService scripts, ObjectMapper mapper,
            com.acttub.actingapi.platform.observability.LlmTelemetry telemetry, Clock clock, ObjectProvider<ScriptPlan> plan,
            @Value("${SAMPLE_SCRIPT_FREE_DAILY_LIMIT:3}") int freeDailyLimit,
            @Value("${SAMPLE_SCRIPT_PRO_DAILY_LIMIT:20}") int proDailyLimit) {
        return new ScriptCocreateService(cocreations, model, scripts, mapper, telemetry, clock,
                bound -> ThreadLocalRandom.current().nextInt(bound), plan.getIfAvailable(() -> ScriptPlan.UNLIMITED),
                new ScriptCocreateService.DailyLimits(freeDailyLimit, proDailyLimit));
    }
}
