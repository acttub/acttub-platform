package com.acttub.actingapi.reading.reading.adapter;

import java.time.Clock;

import com.acttub.actingapi.platform.observability.LlmTelemetry;
import com.acttub.actingapi.reading.reading.adapter.gen.GeminiActiChatModel;
import com.acttub.actingapi.reading.reading.app.ActiChatModel;
import com.acttub.actingapi.reading.reading.app.ActiChatRepository;
import com.acttub.actingapi.reading.reading.app.ActiChatService;
import com.acttub.actingapi.reading.reading.app.ScriptPlan;
import com.acttub.actingapi.reading.reading.app.ScriptRepository;
import com.acttub.actingapi.reading.reading.domain.ActiChatRules;
import tools.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 액티한테 질문하기 (SOMA-1423, {@code /v2/acti-chat}). 늘 켜져 있다 — 새 비밀 값 없이 코칭 키 클라이언트(@Primary)를 쓴다.
 * 모델은 {@code ACTTUB_ACTI_CHAT_MODEL}(비면 12/26 실험의 {@code gemini-3-flash-preview}), 하루 질문 수는
 * {@code ACTTUB_ACTI_CHAT_FREE_DAILY}(무료 한도가 걸리는 회원)·{@code ACTTUB_ACTI_CHAT_DAILY}(그 밖)다.
 */
@Configuration(proxyBeanMethods = false)
public class ActiChatConfiguration {

    @Bean
    ActiChatModel actiChatModel(
            Client client,
            @Value("${ACTTUB_ACTI_CHAT_MODEL:gemini-3-flash-preview}") String model) {
        return new GeminiActiChatModel(client, model);
    }

    /** 무료 판정은 리딩 대본 한도와 같은 결제 판정(ScriptPlan)이다. 그 빈이 없는 조립에서는 모두 그 밖의 한도다. */
    @Bean
    ActiChatService actiChatService(
            ActiChatRepository messages, ActiChatModel model, ScriptRepository scripts, ObjectMapper mapper,
            LlmTelemetry telemetry, Clock clock, ObjectProvider<ScriptPlan> plan,
            @Value("${ACTTUB_ACTI_CHAT_FREE_DAILY:" + ActiChatRules.FREE_DAILY + "}") int freeDaily,
            @Value("${ACTTUB_ACTI_CHAT_DAILY:" + ActiChatRules.DAILY + "}") int daily) {
        return new ActiChatService(messages, model, scripts, mapper, telemetry, clock,
                plan.getIfAvailable(() -> ScriptPlan.UNLIMITED), freeDaily, daily);
    }
}
