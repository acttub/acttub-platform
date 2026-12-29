package com.acttub.actingapi.community.community.adapter.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import com.acttub.actingapi.support.FakeObjectStorage;
import org.junit.jupiter.api.Test;

/** 사진을 새 키로 옮길 때 촬영 정보가 따라가지 않고, 옮길 수 없는 때를 가려 답하는지. */
class ObjectStorageCommunityImagesTest {
    private final FakeObjectStorage storage = spy(new FakeObjectStorage());
    private final ObjectStorageCommunityImages images = new ObjectStorageCommunityImages(Optional.of(storage));

    @Test void theCopyHasNoMetadataAndKeepsItsType() {
        storage.putPhoto("old.jpg", "jpg");
        storage.contentTypes.put("old.jpg", "image/jpeg");

        assertThat(images.copyWithoutMetadata("old.jpg", "new.jpg")).isTrue();

        assertThat(new String(storage.heads.get("new.jpg"), StandardCharsets.ISO_8859_1)).doesNotContain("FakeMake");
        assertThat(storage.head("new.jpg").contentType()).isEqualTo("image/jpeg");
    }

    @Test void anUnreadablePhotoIsStillMoved() {
        storage.put("old.jpg", 3);
        storage.heads.put("old.jpg", new byte[] {1, 2, 3});

        assertThat(images.copyWithoutMetadata("old.jpg", "new.jpg")).isTrue();
        assertThat(storage.heads.get("new.jpg")).containsExactly(1, 2, 3);
    }

    @Test void aMissingPhotoNeedsNoCopyAndAChangedOneIsLeftForLater() {
        assertThat(images.copyWithoutMetadata("gone.jpg", "new.jpg")).isTrue();
        assertThat(storage.objects).isEmpty();

        storage.put("old.jpg");
        doReturn(null).when(storage).copy(any(), any(), any());
        assertThat(images.copyWithoutMetadata("old.jpg", "new.jpg")).isFalse();
    }
}
