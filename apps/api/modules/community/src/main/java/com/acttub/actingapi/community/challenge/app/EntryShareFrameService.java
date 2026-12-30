package com.acttub.actingapi.community.challenge.app;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import com.acttub.actingapi.community.challenge.app.EntryRepository.ShareFrameSource;
import com.acttub.actingapi.community.challenge.domain.ShareFrames;
import com.acttub.actingapi.library.video.app.VideoObjectCleanup;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.ApiValidationException;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * 인스타 공유·영상 저장에 씌우는 프레임 (challenge.entry 공유 프레임, SOMA-1156). 본인 참여작에만 만든다.
 *
 * <p><b>영상</b>은 오래 걸리므로 요청 스레드에서 만들지 않는다. 처음 요청이 자기 실행기(스레드 하나, ffmpeg 는
 * {@code FfmpegLock} 차례)에 맡기고 {@code rendering} 을 돌려주면 앱이 같은 요청을 다시 보내 기다린다. 만든 영상은 참여작에
 * 키를 적어 두고 다음부터 바로 내준다. 만드는 중·실패는 이 프로세스의 메모리에만 있다 — 재시작으로 잃으면 다음 요청이 다시
 * 만든다. 실패는 한 번 {@code failed} 로 알리고 지운다. 그다음 요청이 다시 만든다.
 *
 * <p><b>미리보기</b>는 영상 한 장면이라 요청 안에서 만든다(저장소 주소에서 한 장면만 읽는다). 이것도 키를 적어 둔다.
 * 같은 미리보기를 함께 부르면 한 번만 만들어 나눠 갖고, 동시에 만드는 수는 {@value #PREVIEWS_AT_ONCE} 이다. 나머지는 온 순서대로 기다린다.
 */
@Service
public class EntryShareFrameService {
    private enum State { RENDERING, FAILED }

    static final int PREVIEWS_AT_ONCE = 2;

    private final EntryRepository entries;
    private final EntryShareFrames frames;
    private final EntryMedia media;
    private final VideoObjectCleanup cleanup;
    private final FailureReporter failures;
    private final Executor executor;
    private final Clock clock;
    private final Map<String, State> jobs = new ConcurrentHashMap<>();
    private final Map<String, FutureTask<String>> previews = new ConcurrentHashMap<>();
    private final Semaphore previewSlots = new Semaphore(PREVIEWS_AT_ONCE, true);

    public EntryShareFrameService(EntryRepository entries, EntryShareFrames frames, EntryMedia media, VideoObjectCleanup cleanup,
                                  FailureReporter failures, @Qualifier("shareFrameRenderExecutor") Executor executor, Clock clock) {
        this.entries = entries; this.frames = frames; this.media = media; this.cleanup = cleanup; this.failures = failures;
        this.executor = executor; this.clock = clock;
    }

    @Schema(name = "ChallengeEntryShareFrameVideo", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record FrameVideo(
            @Schema(requiredMode = REQUIRED, allowableValues = {"rendering", "ready", "failed"}, description = """
                    rendering 이면 만드는 중이라 같은 요청을 다시 보낸다. failed 는 한 번만 알리고, 그다음 요청이 다시
                    만든다.""") String status,
            @Schema(requiredMode = REQUIRED, nullable = true, description = "ready 일 때만. 10분 동안 받을 수 있는 mp4 주소")
            String videoUrl) { }

    @Schema(name = "ChallengeEntryShareFramePreview", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record FramePreview(
            @Schema(requiredMode = REQUIRED, description = "10분 동안 받을 수 있는 JPEG 주소(폭 540)") String imageUrl) { }

    public FrameVideo video(UUID owner, UUID entryId, String frameId) {
        ShareFrames.Frame frame = frame(frameId, "body");
        ShareFrameSource source = framable(entries.shareFrameSource(owner, entryId));
        String name = ShareFrames.videoKey(source.objectKey(), entryId, frame, source.mosaic());
        Optional<String> made = ShareFrames.made(source.renderedKeys(), name);
        if (made.isPresent()) return new FrameVideo("ready", media.playbackUrl(made.get()));
        if (jobs.remove(name, State.FAILED)) return new FrameVideo("failed", null);
        frames.requireConfigured();
        if (jobs.putIfAbsent(name, State.RENDERING) == null) {
            try {
                executor.execute(() -> render(source, frame, name));
            } catch (RejectedExecutionException busy) {
                // 줄이 찼다 — 다음 요청이 다시 맡긴다.
                jobs.remove(name, State.RENDERING);
            }
        }
        return new FrameVideo("rendering", null);
    }

    /**
     * {@code frameId} 가 {@value ShareFrames#NONE} 이면 틀 없이 장면만 보인다(「없음」). 「없음」은 지금처럼 본인 재생과 같은
     * 장면이라 모자이크본을 기다리지 않는다.
     */
    public FramePreview preview(UUID owner, UUID entryId, String frameId) {
        ShareFrames.Frame frame = ShareFrames.NONE.equals(frameId) ? null : frame(frameId, "path");
        ShareFrameSource source = entries.shareFrameSource(owner, entryId);
        if (frame != null) framable(source);
        String name = ShareFrames.previewKey(source.objectKey(), entryId, frame, source.mosaic());
        Optional<String> made = ShareFrames.made(source.renderedKeys(), name);
        if (made.isPresent()) return new FramePreview(media.playbackUrl(made.get()));
        frames.requireConfigured();
        var mine = new FutureTask<>(() -> renderPreview(owner, source, frame, name));
        var running = previews.putIfAbsent(name, mine);
        if (running != null) return new FramePreview(media.playbackUrl(made(running)));
        try {
            mine.run();
            return new FramePreview(media.playbackUrl(made(mine)));
        } finally {
            previews.remove(name, mine);
        }
    }

    private String renderPreview(UUID owner, ShareFrameSource source, ShareFrames.Frame frame, String name) throws InterruptedException {
        previewSlots.acquire();
        try {
            // 기다리는 사이 앞의 요청이 만들었을 수 있다.
            var made = ShareFrames.made(entries.shareFrameSource(owner, source.entryId()).renderedKeys(), name);
            if (made.isPresent()) return made.get();
            String key = ShareFrames.fresh(name);
            UUID hold = entries.holdRendered(source.userId(), key, clock.instant());
            frames.renderPreview(card(source, frame), source.sourceKey(), key);
            cleanup.attemptObjectDelete(entries.attachShareFrame(source, key, hold, clock.instant()));
            return key;
        } finally {
            previewSlots.release();
        }
    }

    /** 만든 미리보기의 키. 만들다 실패했으면 함께 기다리던 요청도 같은 실패를 받는다. */
    private static String made(FutureTask<String> preview) {
        try {
            return preview.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("share frame preview interrupted", interrupted);
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof RuntimeException cause) throw cause;
            throw new IllegalStateException("share frame preview failed", failure.getCause());
        }
    }

    private void render(ShareFrameSource source, ShareFrames.Frame frame, String name) {
        String key = ShareFrames.fresh(name);
        try {
            UUID hold = entries.holdRendered(source.userId(), key, clock.instant());
            frames.renderVideo(card(source, frame), source.sourceKey(), key);
            cleanup.attemptObjectDelete(entries.attachShareFrame(source, key, hold, clock.instant()));
            jobs.remove(name);
        } catch (RuntimeException failure) {
            failures.report(failure, new FailureContext("EntryShareFrameService.render", source.entryId()));
            jobs.put(name, State.FAILED);
        }
    }

    /** 얼굴 가림을 켰는데 모자이크본이 아직 없으면 원본에 씌우지 않고 422 mosaic_not_ready 다(만드는 중·실패 모두). */
    private static ShareFrameSource framable(ShareFrameSource source) {
        if (source.mosaicPending()) throw new ApiException(422, "mosaic_not_ready");
        return source;
    }

    static ShareFrames.Card card(ShareFrameSource source, ShareFrames.Frame frame) {
        return new ShareFrames.Card(frame, source.line(), source.number(), source.authorName(),
                ShareFrames.stampDate(source.createdAt()));
    }

    private static ShareFrames.Frame frame(String id, String place) {
        ShareFrames.Frame frame = ShareFrames.Frame.of(id);
        if (frame == null) throw ApiValidationException.valueError(List.of(place, "frame"), "Value error, invalid frame", id);
        return frame;
    }
}
