package com.acttub.actingapi.reading.reading.domain.script;

import java.time.Duration;

/** 대본 나누기의 숫자 (reading.script 「나누기 작업」). */
public final class ScriptSplitRules {

    /** 한 사람이 하루(한국 날짜)에 넣을 수 있는 나누기 수. 예시 대본·중복은 세지 않는다. */
    public static final int DAILY_IMPORTS = 20;

    /**
     * 서버가 한꺼번에 나누는 대본 수. 나누기는 계산이라 이보다 많이 겹치면 CPU 1.5 인 서버에서 다른 요청이 밀린다. 한 사람은 한 번에 하나다.
     */
    public static final int CONCURRENCY = 2;

    /** 나누기 자리를 기다리는 시간. 넘으면 429 로 다시 시도하게 한다. */
    public static final Duration WAIT = Duration.ofSeconds(20);

    /**
     * 글 하나를 나누는 시간의 상한. 넘으면 멈추고 {@code failed} 로 끝내 자리를 돌려준다. 시험용 대본은 가장 긴 것이 0.14초였고(2026-12-25),
     * 받을 수 있는 가장 긴 글도 1초 안에 나눈다. 서버가 느리고 막 켜졌을 때를 보아 그 열 배로 둔다.
     */
    public static final Duration SPLIT_MAX = Duration.ofSeconds(10);

    /** 나눌 글의 한 줄 길이 상한. 시험용 대본의 가장 긴 줄은 이것의 100분의 1이 안 된다. */
    public static final int LINE_MAX = 20_000;

    /** 성별을 묻는 호출의 재시도 횟수(연결 실패·429·5xx·미완료). 소진하면 성별은 모름이다. */
    public static final int CALL_RETRIES = 2;

    public static final String REASONING_EFFORT = "low";
    /** 답은 배역 {@link LateCastTraits#MAX_CHARACTERS} 명의 짧은 줄이다. 나머지는 모델이 생각하는 몫이다. */
    public static final int MAX_OUTPUT_TOKENS = 16_000;

    private ScriptSplitRules() {
    }

    /** 한 줄이 {@link #LINE_MAX} 를 넘는 글인가. */
    public static boolean lineTooLong(String rawText) {
        return rawText.lines().anyMatch(line -> ScriptRules.length(line) > LINE_MAX);
    }
}
