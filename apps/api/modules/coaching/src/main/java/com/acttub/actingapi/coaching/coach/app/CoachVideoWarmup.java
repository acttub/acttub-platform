package com.acttub.actingapi.coaching.coach.app;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;
import com.acttub.actingapi.coaching.analysis.app.AnalysisContext;
import com.acttub.actingapi.coaching.analysis.app.DirectVideoWarmup;
import com.acttub.actingapi.coaching.analysis.app.DurationResolver;
import com.acttub.actingapi.coaching.analysis.app.UnsupportedMediaError;
import com.acttub.actingapi.library.video.app.VideoUploadWarmup;
import com.acttub.actingapi.integration.observation.DirectVideoModel;
import com.acttub.actingapi.integration.storage.ObjectStorage;

/**
 * 첫 질문용 영상을 미리 준비한다(SOMA-780).
 *
 * <p>앱은 연습을 만든 뒤 '분석 중' 화면에서 분석 작업이 끝나길 기다렸다가 첫 질문을 청한다. 지금까지는 첫 질문 요청이 와서야
 * 영상을 내려받고, 소리를 검사하고, Gemini 에 올리고, 처리가 끝나길 기다렸다(10/20 운영 서버 실측: 78초 영상 올리기 4.2초 +
 * 처리 4.8초, 125초 영상 3.6초 + 5.6초). 분석 작업이 원본을 내려받은 그 자리에서 같은 일을 뒤에서 시작해 두면, 첫 질문은
 * 남은 만큼만 기다린다. 소리 검사·올리기 방식은 첫 질문이 직접 할 때와 똑같다 — 코치가 받는 입력은 바뀌지 않는다.
 *
 * <p>코칭을 시작하지 않고 나간 회차의 영상은 {@link CoachVideoCache} 가 idle 이 지나면 지운다.
 *
 * <p>10/21: 분석 작업보다 앞서, 영상 올리기가 끝난 순간에도 시작한다({@link #uploaded}). 운영에서 앱은 연습을 만든 뒤 약 5초
 * 만에 첫 질문을 청하는데, 준비는 8~12초가 걸려 첫 질문이 남은 만큼 기다렸다. 올리기 끝에서 시작하면 배우가 '질문 받기'를
 * 누르기까지의 시간도 겨친다. 이때는 분석 작업이 다시 올리지 않는다.
 */
public final class CoachVideoWarmup implements DirectVideoWarmup, VideoUploadWarmup {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(CoachVideoWarmup.class);
    /** 한꺼번에 도는 미리 준비의 수. 하나가 보통 7~12초이고 도는 동안 원본(100MiB 이하) 사본을 디스크에 둔다. */
    static final int LIMIT = 8;
    /** 그 가운데 한 사람의 몫. 앱은 연습 하나에 많아야 둘(올리기 끝, 분석 작업)을 시작한다. */
    static final int LIMIT_PER_USER = 2;
    /** 분석 작업이 올리기 끝의 내려받기를 기다리는 최대 시간. 보통 1~2초다. 넘으면 직접 받는다. */
    private static final Duration DOWNLOAD_WAIT = Duration.ofSeconds(60);
    private final Map<UUID, Integer> running = new HashMap<>();
    private final DirectVideoModel model;
    private final CoachVideoCache cache;
    private final CoachVideoUpload uploads;
    /** 올리기 끝 준비가 원본을 내려받는 곳. 없으면 올리기 끝 준비를 하지 않는다(분석 작업만). */
    private final ObjectStorage storage;
    private final Path workDir;
    /** 올리기 끝 준비는 분석보다 먼저 돈다. 분석과 같은 것으로 먼저 재서 쓸 수 없는 영상을 풀거나 보내지 않는다. */
    private final DurationResolver duration;
    /** 코칭 1층 관찰(SOMA-815). 분석 작업이 원본을 넘길 때 배정된 연습이면 함께 시작한다. */
    private CoachLayerOne layerOne = CoachLayerOne.NONE;

    /**
     * @param storage 있으면 영상 올리기가 끝날 때도 준비를 시작한다
     * @param workDir 올리기 끝 준비가 원본을 잠깐 내려받는 폴더
     * @param duration 올리기 끝 준비가 내려받은 원본을 재는 곳
     */
    public CoachVideoWarmup(DirectVideoModel model, CoachVideoCache cache, ObjectStorage storage, Path workDir,
            DurationResolver duration) {
        this(model, cache, storage, workDir, duration, CoachVideoUpload.PROCESSING);
    }

    CoachVideoWarmup(DirectVideoModel model, CoachVideoCache cache, ObjectStorage storage, Path workDir,
            DurationResolver duration, Duration processingWait) {
        this.model = model;
        this.cache = cache == null ? CoachVideoCache.NONE : cache;
        this.uploads = new CoachVideoUpload(model, storage, processingWait);
        this.storage = workDir == null ? null : storage;
        this.workDir = workDir;
        this.duration = duration;
    }

    /** 코칭 1층 관찰을 함께 시작한다(SOMA-815). null 이면 끔. */
    public CoachVideoWarmup withLayerOne(CoachLayerOne layerOne) {
        this.layerOne = layerOne == null ? CoachLayerOne.NONE : layerOne;
        return this;
    }

    /**
     * 영상 올리기가 끝났다: 원본을 내려받아 소리 검사·올리기·처리 대기를 뒤에서 한다. 내려받기도 뒤에서 한다 —
     * 올리기 완료 응답을 늦추지 않는다. 같은 원본을 이미 준비하고 있으면 아무것도 하지 않는다.
     */
    @Override
    public void uploaded(UUID userId, String objectKey, String etag, String contentType) {
        if (model == null || storage == null || !cache.enabled() || objectKey == null || objectKey.isBlank()) return;
        String mimeType = contentType == null || contentType.isBlank() ? "video/mp4" : contentType;
        String label = cache.sourceLabel(objectKey, etag);
        long requested = System.nanoTime();
        var measured = new CompletableFuture<Integer>();
        limited(userId, work -> cache.warmSource(objectKey, etag, measured, work), () -> {
            var timing = new CoachVideoUpload.Timing("upload", requested);
            Path local;
            try {
                local = download(objectKey, etag, measured);
            } catch (UnsupportedMediaError unusable) {
                // 코칭을 시작하면 분석이 같은 까닭으로 닫는다.
                return null;
            } finally {
                measured.complete(null);
            }
            timing.downloaded();
            return uploads.prepare(local, mimeType, label, timing);
        });
    }

    /** 올리기 끝에서 이미 준비하고 있는 원본이면 그때 잰 길이. 1층 관찰과 얼굴 가리기는 파일이 필요해 분석 작업이 받는다. */
    @Override
    public Integer checkedDuration(AnalysisContext context) {
        if (context.faceMosaic() || layerOne.wants(context.sessionId(), context.userId())) return null;
        return cache.sourceDuration(new CoachVideoCache.Key(context.sessionId(), context.objectKey(), context.etag()), DOWNLOAD_WAIT);
    }

    /**
     * 자리가 있을 때만 준비를 시작한다. 없으면 줄 세우지 않고 건너뛴다 — 첫 질문이 직접 준비하므로 늦어질 뿐이다.
     *
     * @return 준비를 시작했으면 true
     */
    private boolean limited(UUID userId, Predicate<Supplier<CoachVideoCache.Prepared>> begin,
            Supplier<CoachVideoCache.Prepared> work) {
        synchronized (running) {
            int mine = running.getOrDefault(userId, 0);
            if (mine >= LIMIT_PER_USER || running.values().stream().mapToInt(Integer::intValue).sum() >= LIMIT) {
                LOG.info("coach warm skipped mine={}", mine);
                return false;
            }
            running.put(userId, mine + 1);
        }
        boolean begun = false;
        try {
            begun = begin.test(() -> {
                try {
                    return work.get();
                } finally {
                    release(userId);
                }
            });
            return begun;
        } finally {
            if (!begun) release(userId);
        }
    }

    private void release(UUID userId) {
        synchronized (running) {
            running.computeIfPresent(userId, (user, count) -> count == 1 ? null : count - 1);
        }
    }

    /** 원본을 내려받아 잰다. 받지 못하거나 쓸 수 없는 영상이면 준비하지 않는다 — 첫 질문이 직접 한다. */
    private Path download(String objectKey, String etag, CompletableFuture<Integer> measured) {
        Path local = uploads.download(objectKey, etag, workDir, "coach-upload-");
        try {
            measured.complete(duration.durationMs(local));
            return local;
        } catch (RuntimeException failure) {
            deleteQuietly(local);
            throw failure;
        }
    }

    @Override
    public void warm(AnalysisContext context, Path file) {
        if (context != null && file != null) {
            try {
                layerOne.start(context.sessionId(), context.userId(), file, context.mimeType(),
                        new CoachLayerOne.Scene(context.situation(), context.characterContext(), context.goal()));
            } catch (RuntimeException ignored) {
                // 1층은 덤이다. 실패해도 코칭은 지금처럼 간다.
            }
        }
        if (model == null || !cache.enabled() || context == null || file == null) return;
        if (context.sessionId() == null || context.objectKey() == null) return;
        if (context.faceMosaic()) {
            // 얼굴 가리기: 분석 작업이 넘긴 파일은 얼굴을 가린 사본이다. 올리기 끝에서 원본으로 시작한 준비는 버리고(올린 원본은
            // 지운다) 사본으로 다시 준비한다. 키를 따로 써서 첫 질문이 원본 준비를 가져가지 않는다.
            cache.discardSource(context.objectKey(), context.etag());
            var masked = new CoachVideoCache.Key(context.sessionId(),
                    CoachVideoCache.faceMosaicSource(context.objectKey()), context.etag());
            warmCopy(context.userId(), masked, file, "video/mp4");
            return;
        }
        var key = new CoachVideoCache.Key(context.sessionId(), context.objectKey(), context.etag());
        // 올리기가 끝났을 때 이미 같은 원본을 준비하고 있다 — 첫 질문이 그것을 가져간다.
        if (cache.warmingSource(key)) return;
        String mimeType = context.mimeType() == null || context.mimeType().isBlank() ? "video/mp4" : context.mimeType();
        warmCopy(context.userId(), key, file, mimeType);
    }

    private void warmCopy(UUID userId, CoachVideoCache.Key key, Path file, String mimeType) {
        String label = cache.label(key);
        // 분석 작업은 이 호출이 끝나면 원본 임시 파일을 지운다 — 뒤에서 쓸 사본을 지금 만든다.
        Path made = null;
        try {
            // 분석 작업의 임시 파일과 같은 폴더에 둔다.
            made = Files.createTempFile(file.toAbsolutePath().getParent(), "coach-warm-", ".video");
            Files.copy(file, made, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failure) {
            if (made != null) deleteQuietly(made);
            throw new UncheckedIOException(failure);
        }
        Path copy = made;
        long requested = System.nanoTime();
        String source = key.objectKey() != null && key.objectKey().endsWith("#face-mosaic") ? "analysis_mosaic" : "analysis";
        if (!limited(userId, work -> cache.warm(key, work),
                () -> uploads.prepare(copy, mimeType, label, new CoachVideoUpload.Timing(source, requested)))) deleteQuietly(copy);
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 임시 파일 정리 실패는 코칭에 영향이 없다.
        }
    }
}
