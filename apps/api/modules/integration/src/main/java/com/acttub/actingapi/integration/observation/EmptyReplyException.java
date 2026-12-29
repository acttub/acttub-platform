package com.acttub.actingapi.integration.observation;

/** 모델이 배우에게 보일 글을 끝까지 쓰지 못했다(빈 답, 출력 한도에 걸려 끊긴 답). 부르는 쪽이 한 번 더 쓰게 할 수 있다. */
public final class EmptyReplyException extends IllegalStateException {

    public EmptyReplyException(String message) {
        super(message);
    }
}
