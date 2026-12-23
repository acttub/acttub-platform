package com.acttub.actingapi.community.community.app;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** 피드백 요청이 보관함(library)의 영상에 요구하는 것(community.feedback). 구현은 보관함 서비스를 부른다. */
public interface FeedbackVideos {

    /**
     * 내 영상이고 파일이 남아 있는지 보고 길이(밀리초)를 돌려준다.
     *
     * @throws com.acttub.actingapi.platform.web.ApiException 404 video_not_found, 422 video_not_ready
     */
    int requireShareable(UUID userId, UUID videoId);

    /** 짧은 재생 주소. 영상이 없거나 이제 {@code ownerId} 의 것이 아니거나 파일이 파기됐거나 스토리지가 없으면 비어 있다. */
    Optional<Playable> playable(UUID ownerId, UUID videoId);

    record Playable(String url, Instant expiresAt) {
    }
}
