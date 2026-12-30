package com.acttub.actingapi.coaching.memory.adapter;

import java.time.Clock;

import com.acttub.actingapi.coaching.coach.app.CoachProfile;
import com.acttub.actingapi.coaching.memory.app.ActorMemoryUpdateWorker;
import com.acttub.actingapi.coaching.memory.app.ActorMemoryUpdates;
import com.acttub.actingapi.coaching.memory.app.MemoryExtractor;
import com.acttub.actingapi.integration.llm.OpenAiTextGenerators;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.LlmTelemetry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 0.1.0 기억 갱신 워커의 조립 (practice.memory). 큐는 {@code ai_jobs}, 저장은 {@code actor_memories} 다.
 */
@Configuration(proxyBeanMethods = false)
class ActorMemoryWorkerConfiguration {

    @Bean
    ActorMemoryUpdateWorker actorMemoryUpdateWorker(
            ActorMemoryUpdates updates,
            MemoryExtractor extractor,
            CoachProfile profiles,
            OpenAiTextGenerators generators,
            Clock clock,
            FailureReporter failureReporter,
            LlmTelemetry telemetry) {
        return new ActorMemoryUpdateWorker(updates, extractor, profiles, generators.memory(), clock, failureReporter, telemetry);
    }
}
