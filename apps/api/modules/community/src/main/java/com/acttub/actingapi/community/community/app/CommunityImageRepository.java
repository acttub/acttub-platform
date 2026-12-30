package com.acttub.actingapi.community.community.app;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 게시판 사진의 올리기 장부({@code community_post_images}). 글에 붙이고 떼는 일은 {@link CommunityRepository} 가 한다. */
public interface CommunityImageRepository {

    /**
     * 올릴 자리를 만든다. 글에 붙지 않은 이 사람의 올리기(올라왔거나 아직 시한이 남은 것)가 {@code pendingLimit} 개 이상이면 만들지 않고 거짓.
     */
    boolean begin(PendingImage image, int pendingLimit, Instant now);

    /** 이 사람이 올린 사진 하나. 없거나 남의 것이면 {@code null}. */
    PendingImage find(UUID uploaderId, UUID imageId);

    /** 올라온 것을 확인했다. */
    void markUploaded(UUID imageId, Instant now);

    /**
     * {@code before} 전에 만들어지고 글에 붙지 않은 행을 지우고 객체 삭제를 장부에 올린다.
     *
     * @return 장부의 id 들
     */
    List<UUID> sweepUnattached(Instant before, Instant now);

    /** 익명 글에 붙어 있고 객체 키에 올린 사람의 id 가 든 사진. */
    List<LegacyImage> legacyAnonymous(int limit);

    /**
     * 사진의 키를 바꾸고 옛 객체의 삭제를 장부에 올린다. 그사이 행이 지워졌거나 키가 바뀌었으면 행은 두고 새 객체의 삭제를 올린다.
     *
     * @return 장부의 id 들
     */
    List<UUID> rename(LegacyImage image, String objectKey, Instant now);

    record LegacyImage(UUID id, UUID uploaderId, String objectKey, Instant expiresAt) {
    }

    record PendingImage(
            UUID id,
            UUID uploaderId,
            UUID postId,
            String objectKey,
            String mimeType,
            long sizeBytes,
            Instant expiresAt,
            boolean uploaded) {
    }
}
