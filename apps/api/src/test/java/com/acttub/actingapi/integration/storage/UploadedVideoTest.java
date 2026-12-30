package com.acttub.actingapi.integration.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.support.FakeObjectStorage;
import org.junit.jupiter.api.Test;

class UploadedVideoTest {
    private final FakeObjectStorage storage = new FakeObjectStorage();

    @Test
    void theCopyHasNoLocationAndTheUploadedFileIsLeftAlone() {
        byte[] video = storage.putVideo("slot.mov");

        StoredObjectMetadata copied = copy("slot.mov", "video.mov");

        assertThat(copied.sizeBytes()).isEqualTo(video.length);
        assertThat(text("video.mov")).doesNotContain("37.5");
        assertThat(text("slot.mov")).contains("37.5");
    }

    @Test
    void aVideoWithoutMetadataIsCopiedAsItIsAndNotRewrittenInPlace() {
        storage.put("slot.mp4", 100);
        StoredObjectMetadata source = storage.head("slot.mp4");

        assertThat(copy("slot.mp4", "video.mp4").etag()).isEqualTo(source.etag());
        assertThat(copy("slot.mp4", "slot.mp4")).isEqualTo(source);
    }

    @Test
    void aFileThatCannotBeReadIsNotCopied() {
        storage.put("slot.mp4", "\0\0\0\u0010ftypisom\0\0\0\0 and the rest".getBytes(StandardCharsets.ISO_8859_1));

        assertThat(copy("slot.mp4", "video.mp4")).isNull();
        assertThat(storage.objects).doesNotContainKey("video.mp4");
    }

    @Test
    void aFullHouseAsksToTryAgain() {
        storage.put("slot.mp4", 100);
        ObjectStorage.Opened source = storage.open("slot.mp4", UploadedVideo.START_BYTES);
        int slots = UploadedPhoto.SLOTS.drainPermits();
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> UploadedVideo.copyWithoutMetadata(storage, "slot.mp4", source, "video.mp4"))
                    .isInstanceOfSatisfying(ApiException.class, busy -> {
                        assertThat(busy.status()).isEqualTo(503);
                        assertThat(busy).hasMessage("video_check_busy");
                    });
            assertThat(Thread.interrupted()).as("멈춤 표시를 지우지 않는다").isTrue();
        } finally {
            Thread.interrupted();
            UploadedPhoto.SLOTS.release(slots);
        }
    }

    private StoredObjectMetadata copy(String from, String to) {
        return UploadedVideo.copyWithoutMetadata(storage, from, storage.open(from, UploadedVideo.START_BYTES), to);
    }

    private String text(String objectKey) {
        return new String(storage.read(objectKey, 0, Integer.MAX_VALUE), StandardCharsets.ISO_8859_1);
    }
}
