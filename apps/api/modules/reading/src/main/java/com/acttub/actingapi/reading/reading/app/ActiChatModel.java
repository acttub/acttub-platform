package com.acttub.actingapi.reading.reading.app;

import java.util.List;

import com.acttub.actingapi.platform.observability.LlmTokens;

/**
 * 액티한테 질문하기(reading.acti-chat, SOMA-1423)의 모델 — 지시문과 대화(마지막이 이번 질문)를 보내고 글 하나를 받는다.
 *
 * <p>막힘(안전 필터)·빈 답·연결 실패는 예외로 던진다. 답의 모양(말풍선·보기)은 부르는 쪽이 읽는다.
 */
public interface ActiChatModel {

    /** @param turns 오래된 순. 마지막은 이번 질문(배우)이다 */
    Reply reply(String instruction, List<Turn> turns);

    /** @param actor 배우의 말이면 참, 액티의 답이면 거짓 */
    record Turn(boolean actor, String text) {
    }

    /** @param tokens 기록에 남길 토큰. 모르면 {@link LlmTokens#unknown()} */
    record Reply(String text, String model, LlmTokens tokens) {
        public Reply(String text, String model) {
            this(text, model, LlmTokens.unknown());
        }
    }
}
