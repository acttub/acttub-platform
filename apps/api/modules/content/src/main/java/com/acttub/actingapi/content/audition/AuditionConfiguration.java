package com.acttub.actingapi.content.audition;

import java.time.Clock;

import com.acttub.actingapi.platform.observability.FailureReporter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 오디션 공고 모아보기의 조립. 꺼진 기동({@code AUDITION_ENABLED=false}, 기본)에도 서비스는 선다 — 목록 경로가 빈
 * {@code items} 를 내야 하기 때문이다. 수집 스케줄러만 켜졌을 때 선다({@code AuditionCollectScheduler}).
 */
@Configuration
class AuditionConfiguration {

    @Bean
    AuditionService auditionService(AuditionSources sources, AuditionRepository postings, FailureReporter failures,
            Clock clock, @Value("${AUDITION_ENABLED:false}") boolean enabled,
            @Value("${AUDITION_SOURCES:" + AuditionRules.DEFAULT_SOURCES + "}") String configuredSources) {
        return new AuditionService(AuditionSettings.of(enabled, configuredSources), sources, postings, failures, clock);
    }
}
