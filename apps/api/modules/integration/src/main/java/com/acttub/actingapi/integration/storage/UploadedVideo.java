package com.acttub.actingapi.integration.storage;

import com.acttub.actingapi.platform.web.ApiException;

/**
 * 기기가 서명 주소로 올린 영상에서 촬영 위치와 기기 정보를 뺀다({@link VideoMetadata}). 앱도 빼고 올리지만 옛 앱과 줄이지 못한
 * 영상은 원본의 정보가 그대로 온다.
 */
public final class UploadedVideo {

    /**
     * 처음에 읽어 둘 앞부분. 앱이 줄여 올린 영상은 목차(5분이면 약 0.3MB)가 이 안에 들어 다시 읽지 않는다. 살필 차례를 기다리는
     * 요청마다 들고 있으므로 더 키우지 않는다.
     */
    public static final int START_BYTES = 512 * 1024;

    private UploadedVideo() {
    }

    /**
     * 촬영 정보를 뺀 사본을 {@code targetKey} 에 만든다. 뺄 것이 없으면 저장소 안에서 그대로 복사한다. 원본과 같은 키를 주면 그 자리에서
     * 고치고, 뺄 것이 없으면 다시 쓰지 않는다.
     *
     * @param source 저장소에서 방금 연 원본. 앞부분은 다시 읽지 않는다
     * @return 만든 사본. 원본이 그 사이 바뀌었거나 영상으로 읽히지 않으면 {@code null}
     * @throws ApiException 살필 자리가 {@link UploadedPhoto#WAIT} 안에 나지 않았다(503 {@code video_check_busy}). 다시 하면 된다
     */
    public static StoredObjectMetadata copyWithoutMetadata(
            ObjectStorage storage, String sourceKey, ObjectStorage.Opened source, String targetKey) {
        Exception busy = UploadedPhoto.acquire(UploadedPhoto.WAIT);
        if (busy != null) {
            throw ApiException.unexpected(503, "video_check_busy", busy);
        }
        try {
            StoredObjectMetadata metadata = source.metadata();
            VideoMetadata found = VideoMetadata.find(
                    metadata.sizeBytes(), source.start(), (offset, length) -> storage.read(sourceKey, offset, length));
            if (!found.isEmpty()) {
                return storage.copy(sourceKey, metadata, targetKey, found);
            }
            return sourceKey.equals(targetKey) ? metadata : storage.copy(sourceKey, metadata, targetKey);
        } catch (VideoMetadata.Unreadable broken) {
            return null;
        } finally {
            UploadedPhoto.SLOTS.release();
        }
    }
}
