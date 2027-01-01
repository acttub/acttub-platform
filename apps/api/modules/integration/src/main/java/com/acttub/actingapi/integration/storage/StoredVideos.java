package com.acttub.actingapi.integration.storage;

import java.util.List;

/** 회원 영상의 객체 키를 아는 쪽(보관함, 참여작의 공유 영상). 이미 올라간 영상의 촬영 정보를 지우는 일이 묻는다. */
public interface StoredVideos {

    /** 파일이 남아 있는 영상 전부. */
    List<String> videoKeys();

    /**
     * 이 키의 파일이 지금부터 가질 검증값. {@code null} 이면 견주지 않는다 — 파일을 다시 쓰는 동안 읽는 쪽이 바뀐 파일로 보지 않게 한다.
     */
    default void expect(String objectKey, String etag) {
    }
}
