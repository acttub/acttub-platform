package com.acttub.actingapi.account.portfolio;

import java.util.Optional;

import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.integration.storage.StoredObjectMetadata;
import com.acttub.actingapi.integration.storage.UploadedPhoto;
import com.acttub.actingapi.platform.web.NoCredentialsError;
import org.springframework.stereotype.Component;

/** 스토리지가 없으면 올리기를 거절하고 조회할 때는 사진 주소만 비운다. */
@Component
class ObjectStoragePortfolioPhotos implements PortfolioPhotoStorage {
    private final Optional<ObjectStorage> configured;

    ObjectStoragePortfolioPhotos(Optional<ObjectStorage> configured) {
        this.configured = configured;
    }

    @Override
    public void requireConfigured() {
        storage();
    }

    @Override
    public String presignUpload(String objectKey, String mimeType, long sizeBytes, int expiresInSeconds) {
        return storage().presignUpload(objectKey, mimeType, sizeBytes, expiresInSeconds);
    }

    @Override
    public Long sizeOf(String objectKey) {
        StoredObjectMetadata metadata = storage().head(objectKey);
        return metadata == null ? null : metadata.sizeBytes();
    }

    @Override
    public boolean removeMetadata(String objectKey, String mimeType, long sizeBytes) {
        return UploadedPhoto.accept(storage(), objectKey, mimeType, sizeBytes);
    }

    @Override
    public String viewUrl(String objectKey, int expiresInSeconds) {
        return configured.map(storage -> storage.presignPlayback(objectKey, expiresInSeconds)).orElse(null);
    }

    private ObjectStorage storage() {
        return configured.orElseThrow(() -> new NoCredentialsError("storage is not configured"));
    }
}
