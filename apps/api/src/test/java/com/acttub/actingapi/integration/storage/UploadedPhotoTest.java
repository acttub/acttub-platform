package com.acttub.actingapi.integration.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.nio.ByteBuffer;
import java.time.Duration;

import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.support.FakeObjectStorage;
import org.junit.jupiter.api.Test;

class UploadedPhotoTest {
    @Test
    void whenEverySlotIsTakenTheRequestGivesUpInsteadOfWaitingForever() {
        ObjectStorage storage = mock(ObjectStorage.class);
        int slots = UploadedPhoto.SLOTS.drainPermits();
        try {
            assertThatThrownBy(() -> UploadedPhoto.removeMetadata(storage, "a.jpg", "image/jpeg", 100, UploadedPhoto.MAX_PIXELS, Duration.ofMillis(20)))
                    .isInstanceOfSatisfying(ApiException.class, busy -> {
                        assertThat(busy.status()).isEqualTo(503);
                        assertThat(busy).hasMessage("photo_check_busy");
                    });
        } finally {
            UploadedPhoto.SLOTS.release(slots);
        }
        verifyNoInteractions(storage);
    }

    /** 파일은 작아도 펼치면 아주 큰 그림은 새로 받지 않는다. 이미 받은 것의 촬영 정보는 크기와 상관없이 지운다. */
    @Test
    void aSmallFileWithAHugePictureIsNotAcceptedButItsMetadataCanStillBeRemoved() {
        FakeObjectStorage storage = new FakeObjectStorage();
        for (int[] size : new int[][] {{5_000, 5_000, 1}, {5_000, 5_001, 0}, {-1, -1, 0}}) {
            byte[] photo = storage.putPhoto("a.png", "png");
            // PNG 의 크기는 머리말 바로 뒤 첫 조각(IHDR)에 있다.
            ByteBuffer.wrap(photo).putInt(16, size[0]).putInt(20, size[1]);
            assertThat(UploadedPhoto.accept(storage, "a.png", "image/png", photo.length)).as(size[0] + "x" + size[1])
                    .isEqualTo(size[2] == 1);
        }
        long bytes = storage.objects.get("a.png");
        assertThat(UploadedPhoto.removeMetadata(storage, "a.png", "image/png", bytes)).isEqualTo(UploadedPhoto.Outcome.CLEANED);
        assertThat(UploadedPhoto.removeMetadata(storage, "a.png", "image/png", bytes)).isEqualTo(UploadedPhoto.Outcome.CLEAN);
    }
}
