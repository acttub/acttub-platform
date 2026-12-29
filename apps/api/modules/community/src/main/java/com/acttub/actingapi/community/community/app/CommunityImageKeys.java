package com.acttub.actingapi.community.community.app;

import java.util.List;
import java.util.UUID;

/**
 * 게시판 사진의 객체 키. 키는 서명한 주소에 그대로 드러나므로 올린 사람을 알 수 있는 값을 넣지 않는다 — {@code community/<사진 id>}.
 *
 * <p>옛 키 {@code community/<사용자 id>/<사진 id>} 는 {@link CommunityImageService#renameAnonymous} 가 새 키로 옮긴다.
 */
public final class CommunityImageKeys {
    private static final String PREFIX = "community/";

    private CommunityImageKeys() {
    }

    static String of(UUID imageId, String suffix) {
        return PREFIX + imageId.toString().replace("-", "") + suffix;
    }

    /** 올린 사람의 id 가 든 옛 키인가. */
    public static boolean namesUploader(String objectKey) {
        return objectKey.indexOf('/', PREFIX.length()) >= 0;
    }

    /** 옛 키를 옮길 새 키. 늘 같은 값이라 옮기다 멈춰도 다시 하면 같은 자리에 놓인다. */
    static String withoutUploader(String objectKey) {
        return PREFIX + objectKey.substring(objectKey.lastIndexOf('/') + 1);
    }

    /** 사진을 지울 때 함께 지울 키. 옛 키는 옮기다 만 사본이 새 키에 있을 수 있다. */
    public static List<String> stored(String objectKey) {
        return namesUploader(objectKey) ? List.of(objectKey, withoutUploader(objectKey)) : List.of(objectKey);
    }
}
