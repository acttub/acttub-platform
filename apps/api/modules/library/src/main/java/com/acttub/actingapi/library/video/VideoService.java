package com.acttub.actingapi.library.video;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.library.video.VideoDtos.Video;
import com.acttub.actingapi.library.video.VideoDtos.VideoIntent;
import com.acttub.actingapi.library.video.VideoDtos.VideoList;
import com.acttub.actingapi.library.video.VideoRepository.Intent;
import com.acttub.actingapi.library.video.VideoShelf.Completed;
import com.acttub.actingapi.library.video.VideoShelf.Copy;
import com.acttub.actingapi.library.video.VideoShelf.NewIntent;
import com.acttub.actingapi.library.video.VideoShelf.Removed;
import com.acttub.actingapi.library.video.VideoShelf.Reserved;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.Hashing;

/**
 * 보관함의 규칙 — 영상은 연습에서 독립한 자산이다 (practice.record, practice.library).
 *
 * <p>올리기는 세 단계다: <b>올릴 자리 받기 · (기기가) 올리기 · 마무리</b>. 예약 장부({@code upload_intents})가
 * 요청 id·본문 지문·객체 키·시한·확정 video_id 를 들고 있어 마무리 재전송이 같은 영상을 돌려준다. 시한이 지난
 * 미확정 객체는 장부가 지운다.
 *
 * <p>거절은 규칙이라 본문이 사유 코드 하나다(CONTRACT §6-2): 파일 {@code video_too_large}, 길이
 * {@code video_too_long}, 총량 {@code video_quota}, 시한 {@code upload_expired}, 아직 안 올라옴
 * {@code video_not_ready}, 참조 {@code video_in_use}, 같은 요청 id 에 다른 본문
 * {@code request_fingerprint_mismatch}.
 *
 * <p><b>바깥 호출(저장소)은 트랜잭션 밖이다</b>(§5-4). 주소를 받고 올라온 객체를 확인하는 일은 여기서 하고,
 * 총량을 세고 영상을 만드는 일은 {@link VideoShelf}가 <b>사용자 행을 잠근 채</b> 한다 — 한도 직전의 동시 업로드 둘 가운데
 * 하나만 확정되는 이유다.
 */
public class VideoService {

    private final VideoRepository videos;
    private final VideoShelf shelf;
    private final VideoStorage storage;
    private final VideoObjectCleanup cleanup;
    private final Clock clock;
    private final VideoUploadWarmup warmup;

    /** @param warmup 올리기가 끝난 영상으로 첫 질문용 준비를 미리 시작한다(SOMA-780). 없으면 하지 않는다 */
    VideoService(VideoRepository videos, VideoShelf shelf, VideoStorage storage, VideoObjectCleanup cleanup,
            Clock clock, VideoUploadWarmup warmup) {
        this.videos = videos;
        this.shelf = shelf;
        this.storage = storage;
        this.cleanup = cleanup;
        this.clock = clock;
        this.warmup = warmup == null ? VideoUploadWarmup.NONE : warmup;
    }

    /**
     * 올릴 자리를 내준다. 기기도 같은 값을 검사하지만 서버가 다시 본다 — 한도를 넘은 메타는 여기서 걸린다.
     *
     * @param contentType 매개변수를 뗀 MP4·MOV 여야 한다. 그 밖은 부르는 쪽이 값 오류(422 배열)로 거절한다
     */
    VideoIntent createIntent(
            UUID userId, boolean guest, UUID requestId, String contentType, long byteSize, int durationMs) {
        refuseIf(byteSize > VideoRules.FILE_MAX_BYTES, 422, "video_too_large");
        refuseIf(durationMs > VideoRules.DURATION_MAX_MS, 422, "video_too_long");
        storage.requireConfigured();
        Instant now = clock.instant();
        NewIntent intent = new NewIntent(requestId, fingerprint(contentType, byteSize, durationMs),
                VideoRules.slotKey(userId, requestId, contentType), contentType, byteSize, durationMs,
                now.plus(VideoRules.INTENT_TTL));
        Reserved reserved = shelf.reserve(userId, intent, VideoRules.quotaBytes(guest), now);
        switch (reserved.outcome()) {
            case QUOTA -> throw new ApiException(422, "video_quota");
            case MISMATCH -> throw new ApiException(422, "request_fingerprint_mismatch");
            default -> { }
        }
        // 재전송이면 먼저 예약한 키로 주소를 다시 만든다 — 기기가 올리다 만 객체를 이어 올린다. 끝난 예약이면 버릴 자리다.
        long seconds = Math.max(1, Duration.between(now, reserved.addressExpiresAt()).toSeconds());
        String uploadUrl = storage.presignUpload(reserved.objectKey(), contentType, byteSize, Math.toIntExact(seconds));
        return new VideoIntent(reserved.intentId(), uploadUrl, reserved.expiresAt());
    }

    /**
     * 올라온 것을 확인하고 보관함에 영상을 만든다. 판정 순서가 응답을 가른다 — 이미 확정된 예약은 시한을 보기
     * 전에 같은 영상을 돌려주고(응답만 유실된 마무리의 재시도), 시한이 지난 예약은 저장소에 묻기 전에 치운다.
     *
     * <p>영상은 올린 자리가 아니라 <b>새 키로 복사한 파일</b>을 쓴다. 올린 자리는 주소의 시한까지 다시 쓸 수 있지만 새 키는 주소가 나간
     * 적이 없다. 방금 확인한 파일 그대로일 때만 복사하고, 겹친 마무리는 서로 다른 키에 복사하므로 확정된 파일은 바뀌지 않는다. 촬영 위치와
     * 기기 정보는 이 복사에서 빠지므로 보관함의 영상에는 남지 않는다.
     *
     * @param faceMosaic 얼굴 가리기를 켜고 올린 영상(practice.start). 첫 질문용 미리 올리기를 시작하지 않는다 — 원본이 코치 AI 쪽으로
     *                   잠깐이라도 가지 않는다. 그 영상으로 만든 얼굴 가리기 회차는 분석 작업이 만든 가린 사본만 쓴다
     */
    Completion completeIntent(UUID userId, boolean guest, UUID intentId, boolean faceMosaic) {
        storage.requireConfigured();
        Instant now = clock.instant();
        Intent intent = videos.findIntent(userId, intentId);
        refuseIf(intent == null, 404, "upload_intent_not_found");
        if (intent.videoId() != null) {
            VideoView already = videos.find(userId, intent.videoId());
            if (already != null) {
                return new Completion(false, playback(already));
            }
        }
        if (!intent.open(now)) {
            // 이미 닫힌 예약이면 치울 것이 없다. 영상을 지운 예약으로도 다시 만들지 않는다.
            cleanup.attemptObjectDelete(shelf.expireIntent(userId, intentId, now));
            throw new ApiException(422, "upload_expired");
        }
        VideoStorage.Uploaded uploaded = storage.open(intent.objectKey());
        refuseIf(uploaded == null || uploaded.stored().byteSize() != intent.byteSize()
                || !VideoRules.looksLikeVideo(uploaded.start()), 422, "video_not_ready");
        UUID videoId = UUID.randomUUID();
        String objectKey = VideoRules.objectKey(videoId, intent.contentType());
        UUID copyCleanup = shelf.scheduleCopyCleanup(userId, objectKey, now);
        VideoStorage.Stored copied = storage.copy(intent.objectKey(), uploaded, objectKey);
        refuseIf(copied == null, 422, "video_not_ready");
        Copy copy = new Copy(videoId, objectKey, copied, copyCleanup);
        Completed completed = shelf.complete(userId, intentId, copy, VideoRules.quotaBytes(guest), now);
        cleanup.attemptObjectDelete(completed.cleanupOperationIds());
        return switch (completed.outcome()) {
            case CREATED -> {
                if (!faceMosaic) warm(userId, objectKey, copied.etag(), completed.video());
                yield new Completion(true, playback(completed.video()));
            }
            case REPLAYED -> new Completion(false, playback(completed.video()));
            case NOT_FOUND -> throw new ApiException(404, "upload_intent_not_found");
            case EXPIRED -> throw new ApiException(422, "upload_expired");
            case QUOTA -> throw new ApiException(422, "video_quota");
        };
    }

    /** 첫 질문용 영상 준비가 실패해도 올리기 완료에는 영향이 없다. */
    private void warm(UUID userId, String objectKey, String etag, VideoView video) {
        try {
            warmup.uploaded(userId, objectKey, etag, video == null ? null : video.contentType());
        } catch (RuntimeException ignored) {
            // 분석 작업이나 첫 질문이 직접 준비한다.
        }
    }

    /** @param created 새로 만들었으면 201, 재전송이면 200 이다 */
    record Completion(boolean created, VideoView video) {
    }

    /**
     * 보관함 목록. 최신 저장순이고 재생 주소는 싣지 않는다 — 한 쪽에서 서른 개의 주소를 만들 이유가 없고 상세를
     * 열 때 새로 받는다. <b>포스터 주소는 싣는다</b> — 목록이 미리보기를 보여 주는 자리다(서명은 서버 안의 계산이라
     * 바깥 호출이 없다).
     */
    VideoList list(UUID userId, String filter, String cursor) {
        Cursor after = Cursor.decode(cursor);
        Instant since = "recent7".equals(filter) ? clock.instant().minus(VideoRules.RECENT_WINDOW) : null;
        int limit = VideoRules.PAGE_SIZE;
        List<VideoView> rows = videos.page(userId, "favorite".equals(filter), since, after.at(), after.id(), limit + 1);
        String next = null;
        if (rows.size() > limit) {
            VideoView last = rows.get(limit - 1);
            next = new Cursor(last.createdAt(), last.id()).encode();
        }
        return new VideoList(rows.stream().limit(limit).map(this::poster).map(Video::of).toList(), next);
    }

    /** 저장 시각이 같은 영상은 id 순서로 넘긴다. 못 읽는 커서는 처음부터다. */
    private record Cursor(Instant at, UUID id) {
        String encode() {
            return Base64.getUrlEncoder().withoutPadding().encodeToString((at + "|" + id).getBytes(StandardCharsets.UTF_8));
        }

        static Cursor decode(String raw) {
            if (raw == null || raw.isBlank()) {
                return new Cursor(null, null);
            }
            try {
                String text = new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8);
                int split = text.lastIndexOf('|');
                return new Cursor(Instant.parse(text.substring(0, split)), UUID.fromString(text.substring(split + 1)));
            } catch (RuntimeException unreadable) {
                return new Cursor(null, null);
            }
        }
    }

    /** 영상 상세 — 재생 주소가 붙는다. 파기된 영상은 주소가 없다. */
    VideoView find(UUID userId, UUID videoId) {
        return playback(require(videos.find(userId, videoId)));
    }

    /**
     * 연습 영상으로 피드백을 요청할 수 있는 영상인지 본다(community.feedback, SOMA-1307). 내 영상이고 파일이 남아 있어야 한다.
     *
     * @return 길이를 담은 영상(재생 주소는 싣지 않는다)
     * @throws ApiException 404 video_not_found(없거나 남의 것), 422 video_not_ready(파일이 파기됨)
     */
    public VideoView requireShareable(UUID userId, UUID videoId) {
        VideoView video = require(videos.find(userId, videoId));
        refuseIf(video.purgedAt() != null, 422, "video_not_ready");
        return video;
    }

    /**
     * 요청 글을 볼 수 있는 사람에게 줄 짧은 재생 주소(10분). 영상이 없거나 {@code ownerId} 의 것이 아니거나 파일이 파기됐거나
     * 스토리지가 없으면 {@code null}. 보관에 동의한 회원이 지운 연습의 영상은 행이 남고 주인만 보관 계정으로 바뀌므로 주인을 꼭 본다.
     * 볼 권한은 부르는 쪽이 글 단위로 이미 확인했다. 주소를 저장하지 않으므로 파기·삭제 뒤에는 새 주소가 나가지 않는다.
     */
    public VideoView playbackForViewer(UUID ownerId, UUID videoId) {
        VideoView video = videos.find(ownerId, videoId);
        if (video == null || video.purgedAt() != null) {
            return null;
        }
        VideoView played = playback(video);
        return played.playbackUrl() == null ? null : played;
    }

    VideoView setFavorite(UUID userId, UUID videoId, boolean favorite) {
        return playback(require(shelf.setFavorite(userId, videoId, favorite, clock.instant())));
    }

    /** 참조(회차·참여작)가 없을 때만 지운다. 있으면 422 {@code video_in_use} 이고 아무것도 지우지 않는다. */
    void delete(UUID userId, UUID videoId) {
        Removed removed = shelf.delete(userId, videoId, clock.instant());
        cleanup.attemptObjectDelete(removed.cleanupOperationIds());
        switch (removed.outcome()) {
            case NOT_FOUND -> throw notFound();
            case IN_USE -> throw new ApiException(422, "video_in_use");
            default -> { }
        }
    }

    /**
     * 파일만 파기한다 — 총량이 가득한 계정이 공간을 되찾는 길이다. 회차·참여작의 기록은 남고 그 영상은 재생
     * 불가로 표시된다. 공개 챌린지 참여작이 쓰는 영상이면 409 {@code video_in_public_entry} 이고 아무것도 지우지 않는다.
     */
    public VideoView purgeFile(UUID userId, UUID videoId) {
        Removed removed = shelf.purgeFile(userId, videoId, clock.instant());
        cleanup.attemptObjectDelete(removed.cleanupOperationIds());
        return switch (removed.outcome()) {
            case PURGED -> removed.video();
            case IN_PUBLIC_ENTRY -> throw new ApiException(409, "video_in_public_entry");
            default -> throw notFound();
        };
    }

    /** 시한이 지난 미확정 예약을 한 번에 정해진 수만큼 치운다. 주기 작업({@code UploadIntentSweepScheduler})이 부른다. */
    int sweepExpiredIntents() {
        List<UUID> scheduled = shelf.sweepExpiredIntents(clock.instant());
        cleanup.attemptObjectDelete(scheduled);
        return scheduled.size();
    }

    private VideoView playback(VideoView video) {
        if (video == null || video.purgedAt() != null) {
            return video;
        }
        VideoView withPoster = poster(video);
        String url = storage.presignPlayback(video.objectKey(), VideoRules.PLAYBACK_TTL_SECONDS);
        if (url == null) {
            return withPoster;
        }
        Instant expiresAt = clock.instant().plusSeconds(VideoRules.PLAYBACK_TTL_SECONDS);
        return withPoster.signed(url, expiresAt, withPoster.posterUrl());
    }

    /** 포스터 주소 — 재생 주소와 같은 수명의 서명 GET 이다. 아직 없거나 파기된 영상은 {@code null} 이다. */
    private VideoView poster(VideoView video) {
        if (video.posterKey() == null || video.purgedAt() != null) {
            return video;
        }
        String url = storage.presignPlayback(video.posterKey(), VideoRules.PLAYBACK_TTL_SECONDS);
        return url == null ? video : video.signed(video.playbackUrl(), video.playbackExpiresAt(), url);
    }

    private static VideoView require(VideoView video) {
        if (video == null) {
            throw notFound();
        }
        return video;
    }

    private static ApiException notFound() {
        return new ApiException(404, "video_not_found");
    }

    /** 형식·크기·길이를 묶은 지문. 같은 요청 id 로 다른 영상을 올리려는 것을 가른다. */
    static String fingerprint(String contentType, long byteSize, int durationMs) {
        return Hashing.sha256Hex("video_intent|" + contentType + "|" + byteSize + "|" + durationMs);
    }
}
