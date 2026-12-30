package com.acttub.actingapi.library.video;

import java.util.List;
import java.util.UUID;

/** 잠근 영상과 포스터. */
public record GroupVideo(UUID id, String objectKey, String posterKey, boolean purged) {
    /** 연습 삭제는 중복을 빼고, 보관함은 영상·포스터 두 칸을 그대로 장부에 올린다. */
    public List<String> objectKeys() {
        return objectKey.equals(posterKey) ? List.of(objectKey) : libraryKeys();
    }

    List<String> libraryKeys() {
        return posterKey == null ? List.of(objectKey) : List.of(objectKey, posterKey);
    }
}
