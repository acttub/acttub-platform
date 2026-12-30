package com.acttub.actingapi.operation;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.integration.storage.StoredObjectMetadata;
import com.acttub.actingapi.integration.storage.StoredPhotos;
import com.acttub.actingapi.integration.storage.StoredVideos;
import com.acttub.actingapi.integration.storage.UploadedPhoto;
import com.acttub.actingapi.integration.storage.UploadedPhoto.Outcome;
import com.acttub.actingapi.integration.storage.UploadedVideo;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 올리기를 마칠 때 촬영 정보를 지우기 전부터 있던 사진과 영상을 한 번 정리한다. 스위치는 꺼 두고, 켜는 법과 되돌릴 수 없다는 것은
 * docs/deploy/DEPLOY-HOME.md 가 적는다.
 *
 * <p>어디까지 했는지 적어 두지 않는다. 지운 파일은 다시 봐도 고칠 것이 없으므로, 중간에 꺼지면 처음부터 다시 본다. 한 파일의 실패는
 * 보고하고 다음 파일로 간다.
 */
@Component
@ConditionalOnProperty(name = "UPLOAD_METADATA_CLEANUP_ENABLED", havingValue = "true")
class UploadMetadataCleanup {
    private static final Logger log = LoggerFactory.getLogger(UploadMetadataCleanup.class);

    private final List<StoredPhotos> photos;
    private final List<StoredVideos> videos;
    private final Optional<ObjectStorage> storage;
    private final FailureReporter failureReporter;

    UploadMetadataCleanup(
            List<StoredPhotos> photos,
            List<StoredVideos> videos,
            Optional<ObjectStorage> storage,
            FailureReporter failureReporter) {
        this.photos = photos;
        this.videos = videos;
        this.storage = storage;
        this.failureReporter = failureReporter;
    }

    @Scheduled(
            fixedDelayString = "${UPLOAD_METADATA_CLEANUP_INTERVAL_MS:86400000}",
            initialDelayString = "${UPLOAD_METADATA_CLEANUP_INITIAL_DELAY_MS:60000}")
    void run() {
        if (storage.isEmpty()) {
            return;
        }
        for (StoredPhotos owner : photos) {
            each("photo", owner.photoKeys(), key -> cleanPhoto(storage.get(), owner, key));
        }
        for (StoredVideos owner : videos) {
            each("video", owner.videoKeys(), key -> cleanVideo(storage.get(), owner, key));
        }
    }

    private void each(String kind, List<String> objectKeys, Function<String, Optional<Outcome>> clean) {
        Map<Outcome, Integer> counts = new EnumMap<>(Outcome.class);
        int failed = 0;
        for (String objectKey : objectKeys) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            try {
                clean.apply(objectKey).ifPresent(outcome -> counts.merge(outcome, 1, Integer::sum));
            } catch (RuntimeException failure) {
                failed++;
                failureReporter.report(failure, new FailureContext("UploadMetadataCleanup.run"));
            }
        }
        log.info("upload metadata cleanup: kind={} cleaned={} already_clean={} unreadable={} failed={}", kind,
                counts.getOrDefault(Outcome.CLEANED, 0), counts.getOrDefault(Outcome.CLEAN, 0),
                counts.getOrDefault(Outcome.UNREADABLE, 0), failed);
    }

    private static Optional<Outcome> cleanPhoto(ObjectStorage storage, StoredPhotos owner, String objectKey) {
        StoredObjectMetadata stored = storage.head(objectKey);
        if (stored == null) {
            return Optional.empty();
        }
        Outcome outcome = UploadedPhoto.removeMetadata(storage, objectKey, stored.contentType(), stored.sizeBytes());
        // 읽고 다시 쓰는 사이에 주인이 지웠으면 방금 쓴 것이 되살아난 객체다.
        if (outcome == Outcome.CLEANED && !owner.photoKeys().contains(objectKey)) {
            storage.delete(objectKey);
        }
        return Optional.of(outcome);
    }

    private static Optional<Outcome> cleanVideo(ObjectStorage storage, StoredVideos owner, String objectKey) {
        ObjectStorage.Opened opened = storage.open(objectKey, UploadedVideo.START_BYTES);
        if (opened == null) {
            return Optional.empty();
        }
        StoredObjectMetadata stored = opened.metadata();
        // 다시 쓰다가 꺼지면 검증값이 빈 채로 남는다. 읽는 쪽은 견주지 않고 쓰며, 다음에 돌 때 채운다.
        owner.expect(objectKey, null);
        StoredObjectMetadata cleaned = UploadedVideo.copyWithoutMetadata(storage, objectKey, opened, objectKey);
        owner.expect(objectKey, (cleaned == null ? stored : cleaned).etag());
        if (cleaned == null) {
            return Optional.of(Outcome.UNREADABLE);
        }
        if (cleaned.etag().equals(stored.etag())) {
            return Optional.of(Outcome.CLEAN);
        }
        if (!owner.videoKeys().contains(objectKey)) {
            storage.delete(objectKey);
        }
        return Optional.of(Outcome.CLEANED);
    }
}
