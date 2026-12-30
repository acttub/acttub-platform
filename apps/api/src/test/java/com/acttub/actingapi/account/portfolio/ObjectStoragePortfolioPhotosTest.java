package com.acttub.actingapi.account.portfolio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.util.Optional;

import com.acttub.actingapi.integration.storage.PhotoUploadType;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.NoCredentialsError;
import org.junit.jupiter.api.Test;

class ObjectStoragePortfolioPhotosTest {
    private final PortfolioPhotoStorage photos = new ObjectStoragePortfolioPhotos(Optional.empty());

    @Test
    void missingStorageLeavesTheViewUsableButRefusesUploads() {
        assertThat(photos.viewUrl("profile/photo.jpg", 60)).isNull();
        assertThat(photos.viewUrl("portfolio/photo.jpg", 60)).isNull();
        assertThatThrownBy(() -> photos.requireUpload("image/jpeg", BigInteger.ONE))
                .isInstanceOf(NoCredentialsError.class);
    }

    @Test
    void formatAndSizeAreCheckedInOrderBeforeAccessingStorage() {
        BigInteger tooLarge = BigInteger.valueOf(PhotoUploadType.MAX_BYTES).add(BigInteger.ONE);
        assertThatThrownBy(() -> photos.requireUpload("video/mp4", tooLarge))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(415))
                .hasMessage("unsupported_media_type");
        assertThatThrownBy(() -> photos.requireUpload("image/jpeg", tooLarge))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(413))
                .hasMessage("upload_too_large");
    }
}
