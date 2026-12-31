package com.acttub.actingapi.platform.config;

/** 코칭·챌린지·상태 확인이 함께 쓰는 Gemini 모델 이름. 자리마다 기본값을 따로 두면 서로 다른 모델을 답한다. */
public final class GeminiModel {

    /** {@code @Value} 에 그대로 넣는다. */
    public static final String VALUE = "${GEMINI_MODEL:gemini-3-flash-preview}";

    private GeminiModel() {}
}
