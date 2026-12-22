package com.acttub.actingapi.integration.ai;

import java.time.Duration;
import java.util.List;

public enum AiCallKind {

    OPENAI_DEFAULT(List.of(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4)), Duration.ofSeconds(120));

    private final List<Duration> waits;
    private final Duration attemptTimeout;

    AiCallKind(List<Duration> waits, Duration attemptTimeout) {
        this.waits = waits;
        this.attemptTimeout = attemptTimeout;
    }

    /** 다시 보내기 전의 대기들. 시도는 이 수보다 하나 많다. */
    public List<Duration> waits() {
        return waits;
    }

    public Duration attemptTimeout() {
        return attemptTimeout;
    }
}
