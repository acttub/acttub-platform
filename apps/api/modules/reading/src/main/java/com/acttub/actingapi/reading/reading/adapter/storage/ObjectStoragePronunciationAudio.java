package com.acttub.actingapi.reading.reading.adapter.storage;

import java.nio.file.Path;
import java.util.Optional;

import com.acttub.actingapi.reading.reading.app.PronunciationAudio;
import com.acttub.actingapi.platform.web.NoCredentialsError;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import org.springframework.stereotype.Component;

/** 채점할 녹음을 오브젝트 스토리지에서 임시 파일로 받는다(SOMA-606). */
@Component
class ObjectStoragePronunciationAudio implements PronunciationAudio {
    private final Optional<ObjectStorage> configured;

    ObjectStoragePronunciationAudio(Optional<ObjectStorage> configured) {
        this.configured = configured;
    }

    @Override
    public void download(String objectKey, Path destination) {
        ObjectStorage storage = configured.orElseThrow(() -> new NoCredentialsError("storage is not configured"));
        try {
            storage.downloadToPath(objectKey, destination);
        } catch (RuntimeException failure) {
            // 끊긴 스레드에서는 저장소에 다시 묻지 않는다
            if (!Thread.currentThread().isInterrupted() && storage.head(objectKey) == null) {
                throw new Missing(objectKey);
            }
            throw failure;
        }
    }
}
