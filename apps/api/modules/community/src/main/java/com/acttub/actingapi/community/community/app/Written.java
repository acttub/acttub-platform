package com.acttub.actingapi.community.community.app;

/** 쓴 글·댓글. {@code created} 가 거짓이면 재전송이라 처음 쓴 것을 다시 준 것이다. */
public record Written<T>(T value, boolean created) {
}
