package com.acttub.actingapi.community.challenge.app;

import com.acttub.actingapi.platform.observability.LlmTokens;

/**
 * 공개 참여작을 검사하는 모델 (SOMA-907). 입력은 참여작 영상 하나, 지시문, 자료(챌린지 대사·캡션)뿐이다 — 올린 사람의
 * 이름·id 는 실을 자리가 없다. 트랜잭션 밖에서 부른다.
 */
public interface EntryModerationModel {
    /** 저장소와 모델이 있는가. 없는 기동(로컬·일부 테스트)에서 워커는 아무것도 집지 않는다. */
    boolean available();

    /** @param material 영상 앞에 함께 보일 회원의 글. 없으면 빈 문자열이다 */
    Output judge(Video video, String instruction, String material);

    record Video(String objectKey, String contentType, int durationMs) { }

    /** @param tokens 기록에 남길 토큰. 모르면 {@link LlmTokens#unknown()} */
    record Output(String text, String model, LlmTokens tokens) {
        public Output(String text, String model) {
            this(text, model, LlmTokens.unknown());
        }
    }
}
