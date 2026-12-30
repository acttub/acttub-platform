package com.acttub.actingapi.library.video;

import java.time.Instant;
import java.util.UUID;

/** 영상과 사용처. 파일을 파기해도 기록은 남는다. 목록은 포스터만, 상세는 재생 주소도 붙인다. */
public record VideoView(
        UUID id, String objectKey, String contentType, long byteSize, int durationMs, boolean favorite,
        Instant purgedAt, Instant createdAt, int practiceCount, int entryCount,
        String practiceTitle, String playbackUrl, Instant playbackExpiresAt, String posterKey, String posterUrl) {

    /** 조회 직후에는 서명 주소가 없다. 두 count(*)는 PostgreSQL이 bigint로 돌려준다. */
    VideoView(UUID id, String objectKey, String contentType, long byteSize, int durationMs, boolean favorite,
            Instant purgedAt, Instant createdAt, String posterKey, long practiceCount, long entryCount,
            String practiceTitle) {
        this(id, objectKey, contentType, byteSize, durationMs, favorite, purgedAt, createdAt,
                (int) practiceCount, (int) entryCount, practiceTitle, null, null, posterKey, null);
    }

    VideoView signed(String playback, Instant expiresAt, String poster) {
        return new VideoView(id, objectKey, contentType, byteSize, durationMs, favorite, purgedAt, createdAt,
                practiceCount, entryCount, practiceTitle, playback, expiresAt, posterKey, poster);
    }
}
