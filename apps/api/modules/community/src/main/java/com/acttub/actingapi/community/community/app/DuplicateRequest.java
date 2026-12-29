package com.acttub.actingapi.community.community.app;

/** 같은 사람의 같은 요청 id 로 쓴 글·댓글이 이미 있다(겹쳐 온 재전송). */
public class DuplicateRequest extends RuntimeException {
    public DuplicateRequest(Throwable cause) {
        super(cause);
    }
}
