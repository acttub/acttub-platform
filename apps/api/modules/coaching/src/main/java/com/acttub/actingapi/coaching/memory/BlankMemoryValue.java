package com.acttub.actingapi.coaching.memory;

/**
 * 다듬고 나니 아무것도 안 남은 값. 예외 타입은 이 값을 쓰는 배우 기억 기능에 둔다(ADR-018).
 *
 * <p>무엇을 응답할지는 부르는 자리가 정한다. 웹에서는 422 지만, 이 규칙 자체는 HTTP 를 모른다.
 */
class BlankMemoryValue extends RuntimeException {

    public BlankMemoryValue() {
        super("memory value is blank after normalization");
    }
}
