package com.acttub.actingapi.library.video;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.integration.storage.StoredVideos;
import com.acttub.actingapi.library.video.VideoRepository.Intent;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 보관함의 쓰기 경계. 파일의 키를 잃기 전에 같은 트랜잭션으로 정리 장부에 올린다.
 * 거절 때도 청소할 파일이 있어 커밋 후에 VideoService가 삭제를 시도하고 결과를 응답으로 바꾼다.
 */
@Service
class VideoShelf implements StoredVideos {
    private final VideoRepository videos;
    private final AccountRowLock accounts;
    private final VideoObjectCleanup cleanup;
    private final TransactionTemplate transaction;

    VideoShelf(VideoRepository videos, AccountRowLock accounts, VideoObjectCleanup cleanup,
            PlatformTransactionManager transactions) {
        this.videos = videos;
        this.accounts = accounts;
        this.cleanup = cleanup;
        this.transaction = new TransactionTemplate(transactions);
    }

    record NewIntent(UUID requestId, String fingerprint, String objectKey, String contentType, long byteSize,
            int durationMs, Instant expiresAt) { }

    enum ReserveOutcome { CREATED, REPLAYED, QUOTA, MISMATCH }

    /** 닫힌 예약에 재전송하면 원래 시한과 새로 내준 주소의 시한이 다르다. */
    record Reserved(ReserveOutcome outcome, UUID intentId, String objectKey, Instant expiresAt, Instant addressExpiresAt) { }

    Reserved reserve(UUID userId, NewIntent intent, long quotaBytes, Instant now) {
        return transaction.execute(tx -> {
            Intent previous = videos.intentOf(userId, intent.requestId());
            if (previous != null) {
                String fingerprint = previous.fingerprint();
                if (fingerprint == null || !intent.fingerprint().equals(fingerprint.strip())) {
                    return new Reserved(ReserveOutcome.MISMATCH, null, null, null, null);
                }
                if (previous.open(now)) {
                    return new Reserved(ReserveOutcome.REPLAYED, previous.id(), previous.objectKey(),
                            previous.expiresAt(), previous.expiresAt());
                }
                // 재전송으로 확정된 영상이 덮어써지지 않게 버릴 자리를 따로 준다.
                String spare = VideoRules.slotKey(userId, UUID.randomUUID(), intent.contentType());
                Instant until = now.plus(VideoRules.INTENT_TTL);
                cleanup.scheduleObjectDelete(userId, List.of(spare), now, until);
                return new Reserved(ReserveOutcome.REPLAYED, previous.id(), spare, previous.expiresAt(), until);
            }
            if (videos.storedBytes(userId) + intent.byteSize() > quotaBytes) {
                return new Reserved(ReserveOutcome.QUOTA, null, null, null, null);
            }
            UUID id = UUID.randomUUID();
            videos.insertIntent(id, userId, intent.objectKey(), intent.contentType(), intent.byteSize(),
                    intent.durationMs(), now, intent.expiresAt(), intent.requestId(), intent.fingerprint());
            return new Reserved(ReserveOutcome.CREATED, id, intent.objectKey(), intent.expiresAt(), intent.expiresAt());
        });
    }

    /** 복사에 앞서 새 키의 삭제를 예약한다. 확정될 때에만 거둔다. */
    UUID scheduleCopyCleanup(UUID userId, String key, Instant now) {
        return transaction.execute(tx ->
                cleanup.scheduleObjectDelete(userId, List.of(key), now, now.plus(VideoRules.INTENT_TTL)));
    }

    record Copy(UUID videoId, String objectKey, VideoStorage.Stored stored, UUID cleanupOperationId) { }

    enum CompleteOutcome { CREATED, REPLAYED, NOT_FOUND, EXPIRED, QUOTA }

    record Completed(CompleteOutcome outcome, VideoView video, List<UUID> cleanupOperationIds) { }

    Completed complete(UUID userId, UUID intentId, Copy copy, long quotaBytes, Instant now) {
        return transaction.execute(tx -> {
            // 사용자 행부터 잡고 총량을 다시 센다. 복사하는 사이 탈퇴했으면 영상은 만들지 않는다.
            Intent intent = accounts.lockActive(userId) ? videos.lockIntent(userId, intentId) : null;
            if (intent == null) {
                return new Completed(CompleteOutcome.NOT_FOUND, null, discard(userId, copy, now));
            }
            if (intent.videoId() != null) {
                VideoView created = videos.find(userId, intent.videoId());
                return new Completed(CompleteOutcome.REPLAYED, created, discard(userId, copy, now));
            }
            if (!intent.pending()) {
                return new Completed(CompleteOutcome.EXPIRED, null, discard(userId, copy, now));
            }
            if (videos.storedBytes(userId) + copy.stored().byteSize() > quotaBytes) {
                expire(intent, now);
                return new Completed(CompleteOutcome.QUOTA, null, discard(userId, copy, now));
            }
            if (!cleanup.cancelObjectDelete(copy.cleanupOperationId())) {
                // 장부가 이미 복사본을 지우기 시작했다. 원본의 자리도 닫는다.
                return new Completed(CompleteOutcome.EXPIRED, null, List.of(expire(intent, now)));
            }
            videos.insert(copy.videoId(), userId, copy.objectKey(), intent.contentType(), copy.stored().byteSize(),
                    intent.durationMs() == null ? 0 : intent.durationMs(), now);
            cleanup.scheduleObjectDelete(userId, List.of(intent.objectKey()), now, intent.expiresAt());
            videos.finalizeIntent(intentId, copy.stored().etag(), now, copy.videoId());
            return new Completed(CompleteOutcome.CREATED, videos.find(userId, copy.videoId()), List.of());
        });
    }

    private List<UUID> discard(UUID userId, Copy copy, Instant now) {
        cleanup.cancelObjectDelete(copy.cleanupOperationId());
        return List.of(cleanup.scheduleObjectDelete(userId, List.of(copy.objectKey()), now, now));
    }

    List<UUID> expireIntent(UUID userId, UUID intentId, Instant now) {
        return transaction.execute(tx -> {
            Intent intent = videos.lockIntent(userId, intentId);
            return intent != null && intent.pending() ? List.of(expire(intent, now)) : List.of();
        });
    }

    List<UUID> sweepExpiredIntents(Instant now) {
        return transaction.execute(tx -> videos.lockOverdueIntents(now).stream().map(intent -> expire(intent, now)).toList());
    }

    private UUID expire(Intent intent, Instant now) {
        videos.expireIntent(intent.id());
        return cleanup.scheduleObjectDelete(intent.userId(), List.of(intent.objectKey()), now, intent.expiresAt());
    }

    VideoView setFavorite(UUID userId, UUID id, boolean favorite, Instant now) {
        return transaction.execute(tx -> videos.setFavorite(userId, id, favorite, now) == 0 ? null : videos.find(userId, id));
    }

    enum RemoveOutcome { DELETED, PURGED, IN_USE, IN_PUBLIC_ENTRY, NOT_FOUND }

    record Removed(RemoveOutcome outcome, VideoView video, List<UUID> cleanupOperationIds) {
        Removed(RemoveOutcome outcome) {
            this(outcome, null, List.of());
        }
    }

    Removed delete(UUID userId, UUID id, Instant now) {
        return transaction.execute(tx -> {
            GroupVideo video = lock(userId, id);
            if (video == null) {
                return new Removed(RemoveOutcome.NOT_FOUND);
            }
            if (videos.referenced(id)) {
                return new Removed(RemoveOutcome.IN_USE);
            }
            videos.deleteTranscript(id);
            videos.forgetVideo(id);
            videos.deleteVideo(id);
            List<UUID> scheduled = video.purged() ? List.of()
                    : List.of(cleanup.scheduleObjectDelete(userId, video.libraryKeys(), now, now));
            return new Removed(RemoveOutcome.DELETED, null, scheduled);
        });
    }

    Removed purgeFile(UUID userId, UUID id, Instant now) {
        return transaction.execute(tx -> {
            GroupVideo video = lock(userId, id);
            if (video == null) {
                return new Removed(RemoveOutcome.NOT_FOUND);
            }
            if (video.purged()) {
                return new Removed(RemoveOutcome.PURGED, videos.find(userId, id), List.of());
            }
            // 참여작의 공개 전환도 같은 행을 잠근다. 잠금을 얻은 뒤에만 공개 여부를 본다.
            if (videos.inPublicEntry(id)) {
                return new Removed(RemoveOutcome.IN_PUBLIC_ENTRY);
            }
            videos.purgeFile(id, now);
            // 모자이크본과 공유 프레임도 같은 장부에 올린다. 역순 잠금을 피하려 참여작은 잠그지 않는다.
            var keys = new ArrayList<>(video.libraryKeys());
            keys.addAll(videos.entryFiles(id));
            UUID scheduled = cleanup.scheduleObjectDelete(userId, keys, now, now);
            return new Removed(RemoveOutcome.PURGED, videos.find(userId, id), List.of(scheduled));
        });
    }

    private GroupVideo lock(UUID userId, UUID id) {
        accounts.lockRow(userId);
        return videos.lockOwned(userId, id);
    }

    record PosterJob(UUID videoId, UUID userId, String objectKey, int durationMs) { }

    PosterJob claimPoster(int maxAttempts) {
        return transaction.execute(tx -> {
            Tuple row = videos.claimPoster(maxAttempts);
            return row == null ? null : new PosterJob(row.get("id", UUID.class), row.get("user_id", UUID.class),
                    row.get("object_key", String.class), row.get("duration_ms", Integer.class));
        });
    }

    List<UUID> attachPoster(PosterJob job, String posterKey, Instant now) {
        return transaction.execute(tx -> {
            // 포스터를 만드는 동안 지워졌거나 주인이 바뀌거나 탈퇴했다면 포스터만 지운다.
            boolean active = accounts.lockActive(job.userId());
            GroupVideo video = videos.lockOwned(job.userId(), job.videoId());
            if (!active || video == null || video.purged()) {
                return List.of(cleanup.scheduleObjectDelete(job.userId(), List.of(posterKey), now, now));
            }
            videos.attachPoster(job.videoId(), posterKey);
            return List.of();
        });
    }

    @Override
    public List<String> videoKeys() {
        return videos.videoKeys();
    }

    @Override
    public void expect(String objectKey, String etag) {
        transaction.executeWithoutResult(tx -> videos.expect(objectKey, etag));
    }
}
