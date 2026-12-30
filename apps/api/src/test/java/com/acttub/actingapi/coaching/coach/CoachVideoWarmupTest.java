package com.acttub.actingapi.coaching.coach;

import com.acttub.actingapi.integration.storage.StoredObjectMetadata;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import com.acttub.actingapi.coaching.analysis.AnalysisContext;
import com.acttub.actingapi.coaching.analysis.DurationResolver;
import com.acttub.actingapi.coaching.analysis.UnsupportedMediaError;
import com.acttub.actingapi.integration.observation.DirectVideoModel;
import com.acttub.actingapi.support.MutableClock;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.Test;

/** 분석 작업이 내려받은 원본으로 첫 질문용 영상을 미리 준비한다(SOMA-780). */
class CoachVideoWarmupTest {
    static final DurationResolver MEASURED = path -> 8000;
    static final UUID USER = UUID.randomUUID();
    final DirectVideoModel model = mock(DirectVideoModel.class);
    final RecordingFailureReporter failures = new RecordingFailureReporter();
    final MutableClock clock = new MutableClock(Instant.parse("2026-10-20T09:00:00Z"));
    final DirectVideoModel.Video file = new DirectVideoModel.Video("files/warm", "gemini://warm", "video/mp4", true);

    AnalysisContext context(UUID practice) {
        return new AnalysisContext(UUID.randomUUID(), practice, "owned/video.mp4", "video/mp4", "\"etag\"", 8000,
                "", "", "", "그 외", "", "three_layers_v1", UUID.randomUUID());
    }

    AnalysisContext context(UUID practice, String etag, boolean faceMosaic) {
        return new AnalysisContext(UUID.randomUUID(), practice, "owned/video.mp4", "video/mp4", etag, 8000,
                "", "", "", "그 외", "", "three_layers_v1", USER, faceMosaic);
    }

    Path original() throws Exception {
        Path path = Files.createTempFile("analysis-", ".mp4");
        Files.writeString(path, "original video bytes");
        return path;
    }

    CoachVideoCache.Key key(UUID practice) {
        return new CoachVideoCache.Key(practice, "owned/video.mp4", "etag");
    }

    @Test void uploadsACopyThatOutlivesTheAnalysisFileAndWaitsUntilItIsReady() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures, "prod", Duration.ofMinutes(60));
        var inspection = new DirectVideoModel.InputInspection(true, null, true);
        var inspected = new AtomicReference<String>();
        var uploadedFrom = new AtomicReference<Path>();
        when(model.inspect(any())).thenAnswer(call -> {
            inspected.set(Files.readString(call.getArgument(0)));
            return inspection;
        });
        when(model.upload(any(), eq("video/mp4"), eq(inspection), anyString())).thenAnswer(call -> {
            uploadedFrom.set(call.getArgument(0));
            return file;
        });
        when(model.ready(file)).thenReturn(false, true);
        UUID practice = UUID.randomUUID();
        Path original = original();

        new CoachVideoWarmup(model, cache, null, null, MEASURED).warm(context(practice), original);
        // 분석 작업은 곧바로 원본 임시 파일을 지운다.
        Files.delete(original);

        var prepared = cache.claimWarm(key(practice), Duration.ofSeconds(5), null, null);
        assertThat(prepared).isNotNull();
        assertThat(prepared.video()).isEqualTo(file);
        assertThat(prepared.inspection()).isEqualTo(inspection);
        assertThat(inspected.get()).isEqualTo("original video bytes");
        assertThat(uploadedFrom.get()).isNotEqualTo(original).doesNotExist();
        verify(model).upload(any(), eq("video/mp4"), eq(inspection), startsWith("acttub-coach:prod:" + practice + ":"));
        verify(model, times(2)).ready(file);
        verify(model, never()).delete(any());
        cache.close();
    }

    @Test void withoutLabelsItUploadsTheSameWayTheFirstQuestionWould() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures);
        when(model.inspect(any())).thenReturn(null);
        when(model.upload(any(), eq("video/mp4"), any(), any())).thenReturn(file);
        when(model.ready(file)).thenReturn(true);
        UUID practice = UUID.randomUUID();
        new CoachVideoWarmup(model, cache, null, null, MEASURED).warm(context(practice), original());
        assertThat(cache.claimWarm(key(practice), Duration.ofSeconds(5), null, null).video()).isEqualTo(file);
        verify(model, never()).upload(any(), anyString(), any(), anyString());
        cache.close();
    }

    @Test void silentOrEmptyVideosAreNotUploaded() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures);
        when(model.inspect(any())).thenReturn(new DirectVideoModel.InputInspection(true, null, false));
        UUID practice = UUID.randomUUID();
        new CoachVideoWarmup(model, cache, null, null, MEASURED).warm(context(practice), original());
        var prepared = cache.claimWarm(key(practice), Duration.ofSeconds(5), null, null);
        assertThat(prepared.video()).isNull();
        assertThat(prepared.inspection().unusableAudio()).isTrue();
        verify(model, never()).upload(any(), anyString(), any(), any());
        verify(model, never()).upload(any(), anyString(), any(), anyString());
        cache.close();
    }

    @Test void aVideoThatFailsProcessingIsDeletedAndTheFirstQuestionUploadsItself() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures);
        var inspection = new DirectVideoModel.InputInspection(true, null, true);
        when(model.inspect(any())).thenReturn(inspection);
        when(model.upload(any(), eq("video/mp4"), eq(inspection), any())).thenReturn(file);
        when(model.ready(file)).thenThrow(new IllegalStateException("video processing failed"));
        UUID practice = UUID.randomUUID();
        new CoachVideoWarmup(model, cache, null, null, MEASURED).warm(context(practice), original());
        assertThat(cache.claimWarm(key(practice), Duration.ofSeconds(5), null, null)).isNull();
        verify(model).delete(file);
        assertThat(failures.contexts()).contains("CoachVideoCache.warm");
        cache.close();
    }

    @Test void aDisabledCacheTouchesNothing() throws Exception {
        new CoachVideoWarmup(model, CoachVideoCache.NONE, null, null, MEASURED).warm(context(UUID.randomUUID()), original());
        verifyNoInteractions(model);
    }

    @Test void missingFactsMeanNoWarmupAndABlankTypeIsTreatedAsMp4() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures);
        var warmup = new CoachVideoWarmup(model, cache, null, null, MEASURED);
        warmup.warm(new AnalysisContext(UUID.randomUUID(), UUID.randomUUID(), null, "video/mp4", "e", 8000,
                "", "", "", "그 외", "", "three_layers_v1", UUID.randomUUID()), original());
        warmup.warm(null, original());
        warmup.warm(context(UUID.randomUUID()), null);
        verifyNoInteractions(model);

        when(model.inspect(any())).thenReturn(null);
        when(model.upload(any(), eq("video/mp4"), any(), any())).thenReturn(file);
        when(model.ready(file)).thenReturn(true);
        UUID practice = UUID.randomUUID();
        warmup.warm(new AnalysisContext(UUID.randomUUID(), practice, "owned/video.mp4", " ", "etag", 8000,
                "", "", "", "그 외", "", "three_layers_v1", UUID.randomUUID()), original());
        assertThat(cache.claimWarm(key(practice), Duration.ofSeconds(5), null, null).video()).isEqualTo(file);
        cache.close();
    }

    @Test void anUnreadableAnalysisFileIsAnErrorTheAnalysisIgnores() {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures);
        assertThatThrownBy(() -> new CoachVideoWarmup(model, cache, null, null, MEASURED).warm(context(UUID.randomUUID()),
                Path.of(System.getProperty("java.io.tmpdir"), "no-such-analysis-" + UUID.randomUUID() + ".mp4")))
                .isInstanceOf(java.io.UncheckedIOException.class);
        assertThat(cache.warmingSize()).isZero();
        cache.close();
    }

    @Test void processingThatNeverFinishesTimesOutAndDeletesTheUpload() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures);
        when(model.inspect(any())).thenReturn(null);
        when(model.upload(any(), eq("video/mp4"), any(), any())).thenReturn(file);
        when(model.ready(file)).thenReturn(false);
        doThrow(new IllegalStateException("delete failed")).when(model).delete(file);
        UUID practice = UUID.randomUUID();
        new CoachVideoWarmup(model, cache, null, null, MEASURED, Duration.ofMillis(600), CoachLayerOne.NONE).warm(context(practice), original());
        assertThat(cache.claimWarm(key(practice), Duration.ofSeconds(5), null, null)).isNull();
        verify(model).delete(file);
        assertThat(failures.contexts()).contains("CoachVideoCache.warm");
        cache.close();
    }

    @Test void aFailedInspectionUploadsNothingAndHasNothingToDelete() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures);
        when(model.inspect(any())).thenThrow(new IllegalStateException("audio decoder failed"));
        UUID practice = UUID.randomUUID();
        new CoachVideoWarmup(model, cache, null, null, MEASURED, Duration.ofSeconds(5), CoachLayerOne.NONE).warm(context(practice), original());
        assertThat(cache.claimWarm(key(practice), Duration.ofSeconds(5), null, null)).isNull();
        verify(model, never()).upload(any(), anyString(), any(), any());
        verify(model, never()).delete(any());
        cache.close();
    }

    // --- 10/21: 올리기가 끝난 순간 시작하는 준비 ---

    ObjectStorage storageWith(String etag) {
        ObjectStorage storage = mock(ObjectStorage.class);
        when(storage.downloadToPath(eq("owned/video.mp4"), any())).thenAnswer(call -> {
            Files.writeString(call.getArgument(1), "uploaded video bytes");
            return new StoredObjectMetadata(20, "video/mp4", etag);
        });
        return storage;
    }

    Path workDir() throws Exception {
        return Files.createTempDirectory(Path.of(System.getProperty("java.io.tmpdir")), "coach-warm-test-");
    }

    @Test void aFinishedUploadIsPreparedAndTheAnalysisJobDoesNotUploadAgain() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures, "prod", Duration.ofMinutes(60));
        Path work = workDir();
        var inspection = new DirectVideoModel.InputInspection(true, null, true);
        var inspected = new AtomicReference<String>();
        when(model.inspect(any())).thenAnswer(call -> {
            inspected.set(Files.readString(call.getArgument(0)));
            return inspection;
        });
        when(model.upload(any(), eq("video/mp4"), eq(inspection), anyString())).thenReturn(file);
        when(model.ready(file)).thenReturn(true);

        new CoachVideoWarmup(model, cache, storageWith("\"etag\""), work, MEASURED).uploaded(USER, "owned/video.mp4", "etag", null);
        UUID practice = UUID.randomUUID();
        assertThat(cache.warmingSource(key(practice))).isTrue();
        Path original = original();
        new CoachVideoWarmup(model, cache, null, null, MEASURED).warm(context(practice), original);
        Files.delete(original);

        var prepared = cache.claimWarm(key(practice), Duration.ofSeconds(5), null, null);
        assertThat(prepared).isNotNull();
        assertThat(prepared.video()).isEqualTo(file);
        assertThat(inspected.get()).isEqualTo("uploaded video bytes");
        verify(model, times(1)).upload(any(), eq("video/mp4"), eq(inspection), startsWith("acttub-coach:prod:upload:"));
        try (var left = Files.list(work)) {
            assertThat(left).as("내려받은 원본은 지운다").isEmpty();
        }
        cache.close();
    }

    /** 올리기 끝에서 받아 잰 길이를 분석이 그대로 쓴다. 파일이 더 필요한 회차와 다른 파일에는 알려 주지 않는다. */
    @Test void theLengthMeasuredAtUploadIsRememberedForTheSameFileOnly() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures, "prod", Duration.ofMinutes(60));
        when(model.inspect(any())).thenReturn(new DirectVideoModel.InputInspection(true, null, true));
        when(model.upload(any(), any(), any(), anyString())).thenReturn(file);
        when(model.ready(file)).thenReturn(true);
        var storage = storageWith("\"etag\"");
        var work = workDir();
        DurationResolver measure = path -> 7000;
        var warmup = new CoachVideoWarmup(model, cache, storage, work, measure, CoachVideoUpload.PROCESSING, null);
        UUID practice = UUID.randomUUID();
        assertThat(warmup.checkedDuration(context(practice))).as("올린 뒤 받은 적이 없다").isNull();

        warmup.uploaded(USER, "owned/video.mp4", "etag", "video/mp4");

        assertThat(warmup.checkedDuration(context(practice))).as("받는 중이면 끝나기를 기다린다").isEqualTo(7000);
        assertThat(warmup.checkedDuration(context(practice, "another", false))).as("다른 파일이다").isNull();
        assertThat(warmup.checkedDuration(context(practice, "etag", true))).as("얼굴 가리기는 파일이 필요하다").isNull();
        try (var layer = new CoachLayerOne((v, m, sc, p, u) -> "", 100, null, CoachPro.NONE)) {
            var withLayer = new CoachVideoWarmup(model, cache, storage, work, measure, CoachVideoUpload.PROCESSING, layer);
            assertThat(withLayer.checkedDuration(context(practice))).as("1층 관찰은 파일이 필요하다").isNull();
        }
        assertThat(warmup.checkedDuration(context(practice))).isEqualTo(7000);
        cache.claimWarm(key(practice), Duration.ofSeconds(5), null, null);
        assertThat(warmup.checkedDuration(context(UUID.randomUUID()))).as("다른 회차가 준비를 가져가면 다시 받아 준비한다").isNull();
        cache.close();
    }

    /** 받지 못했거나, 쓸 수 없는 영상이거나, 모델에 올리지 못했으면 분석이 직접 받는다. */
    @Test void aPreparationThatFailedAtUploadIsLeftToTheAnalysis() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures, "prod", Duration.ofMinutes(60));
        when(model.inspect(any())).thenReturn(new DirectVideoModel.InputInspection(true, null, true));
        when(model.upload(any(), any(), any(), anyString())).thenThrow(new IllegalStateException("model is busy"));
        UUID practice = UUID.randomUUID();
        for (DurationResolver measure : java.util.List.<DurationResolver>of(path -> {
            throw new UnsupportedMediaError("too long");
        }, path -> 7000)) {
            var warmup = new CoachVideoWarmup(model, cache, storageWith("etag"), workDir(), measure);
            warmup.uploaded(USER, "owned/video.mp4", "etag", "video/mp4");
            for (int i = 0; i < 500 && cache.warmingSource(key(practice)); i++) Thread.sleep(10);
            assertThat(warmup.checkedDuration(context(practice))).isNull();
        }
        cache.close();
    }

    /** 얼굴 가리기 회차: 올리기 끝에서 원본으로 시작한 준비는 버리고(올린 원본은 지운다), 분석 작업이 넘긴 사본으로 준비한다. */
    @Test void aFaceMosaicPracticeDropsTheOriginalUploadAndPreparesTheMaskedCopy() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures, "prod", Duration.ofMinutes(60));
        Path work = workDir();
        var originalUpload = new DirectVideoModel.Video("files/original", "gemini://original", "video/mp4", true);
        var inspection = new DirectVideoModel.InputInspection(true, null, true);
        when(model.inspect(any())).thenReturn(inspection);
        when(model.upload(any(), eq("video/mp4"), eq(inspection), anyString())).thenAnswer(call ->
                "masked video bytes".equals(Files.readString(call.getArgument(0))) ? file : originalUpload);
        when(model.ready(any())).thenReturn(true);

        new CoachVideoWarmup(model, cache, storageWith("\"etag\""), work, MEASURED).uploaded(USER, "owned/video.mp4", "etag", null);
        UUID practice = UUID.randomUUID();
        Path masked = Files.createTempFile("analysis-masked-", ".mp4");
        Files.writeString(masked, "masked video bytes");
        var context = context(practice);
        new CoachVideoWarmup(model, cache, null, null, MEASURED).warm(new AnalysisContext(context.operationId(), practice, context.objectKey(),
                "video/quicktime", context.etag(), 8000, "", "", "", "그 외", "", "three_layers_v1", context.userId(), true),
                masked);
        Files.delete(masked);

        assertThat(cache.warmingSource(key(practice))).as("원본 준비는 남지 않는다").isFalse();
        var prepared = cache.claimWarm(new CoachVideoCache.Key(practice,
                CoachVideoCache.faceMosaicSource("owned/video.mp4"), "etag"), Duration.ofSeconds(5), null, null);
        assertThat(prepared).isNotNull();
        assertThat(prepared.video()).isEqualTo(file);
        verify(model, org.mockito.Mockito.timeout(5000)).delete(originalUpload);
        verify(model, never()).delete(file);
        cache.close();
    }

    @Test void anOriginalThatChangedAfterUploadIsNotPrepared() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures, "prod", Duration.ofMinutes(60));
        Path work = workDir();
        new CoachVideoWarmup(model, cache, storageWith("other"), work, MEASURED).uploaded(USER, "owned/video.mp4", "etag", "video/mp4");
        assertThat(cache.claimWarm(key(UUID.randomUUID()), Duration.ofSeconds(5), null, null)).isNull();
        verify(model, never()).upload(any(), anyString(), any(), anyString());
        try (var left = Files.list(work)) {
            assertThat(left).isEmpty();
        }
        cache.close();
    }

    @Test void anUnusableOriginalIsNeitherInspectedNorUploadedAndIsNotAnIncident() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures, "prod", Duration.ofMinutes(60));
        Path work = workDir();
        new CoachVideoWarmup(model, cache, storageWith("etag"), work, path -> {
            throw new UnsupportedMediaError("video is too long");
        }).uploaded(USER, "owned/video.mp4", "etag", "video/mp4");
        assertThat(cache.claimWarm(key(UUID.randomUUID()), Duration.ofSeconds(5), null, null)).isNull();
        verifyNoInteractions(model);
        assertThat(failures.reports()).isEmpty();
        try (var left = Files.list(work)) {
            assertThat(left).isEmpty();
        }
        cache.close();
    }

    /** 준비가 끝나지 않는 동안 더 청하면 건너뛴다. 건너뛴 영상은 첫 질문이 직접 준비한다. */
    @Test void preparationsAreLimitedPerPersonAndInTotalAndASlotIsFreedWhenOneEnds() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures, "prod", Duration.ofMinutes(60));
        var release = new java.util.concurrent.CountDownLatch(1);
        ObjectStorage storage = mock(ObjectStorage.class);
        when(storage.downloadToPath(any(), any())).thenAnswer(call -> {
            release.await();
            throw new IllegalStateException("storage down");
        });
        var warmup = new CoachVideoWarmup(model, cache, storage, workDir(), MEASURED);
        for (int i = 0; i < 5; i++) warmup.uploaded(USER, "mine/" + i + ".mp4", "etag", "video/mp4");
        assertThat(cache.sourceWarmingSize()).isEqualTo(CoachVideoWarmup.LIMIT_PER_USER);
        for (int i = 0; i < 20; i++) warmup.uploaded(UUID.randomUUID(), "theirs/" + i + ".mp4", "etag", "video/mp4");
        assertThat(cache.sourceWarmingSize()).isEqualTo(CoachVideoWarmup.LIMIT);

        release.countDown();
        assertThat(cache.claimWarm(new CoachVideoCache.Key(null, "mine/0.mp4", "etag"), Duration.ofSeconds(5), null, null)).isNull();
        for (int i = 0; i < 200 && !cache.warmingSource(new CoachVideoCache.Key(null, "mine/9.mp4", "etag")); i++) {
            warmup.uploaded(USER, "mine/9.mp4", "etag", "video/mp4");
            Thread.sleep(10);
        }
        assertThat(cache.sourceWarmingSize()).as("끝난 자리에 다시 들어간다").isGreaterThanOrEqualTo(CoachVideoWarmup.LIMIT - 1);
        cache.close();
    }

    @Test void aFailedDownloadLeavesNoFileBehind() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures, "prod", Duration.ofMinutes(60));
        Path work = workDir();
        ObjectStorage storage = mock(ObjectStorage.class);
        when(storage.downloadToPath(any(), any())).thenThrow(new IllegalStateException("storage down"));
        new CoachVideoWarmup(model, cache, storage, work, MEASURED).uploaded(USER, "owned/video.mp4", "etag", "video/mp4");
        assertThat(cache.claimWarm(key(UUID.randomUUID()), Duration.ofSeconds(5), null, null)).isNull();
        try (var left = Files.list(work)) {
            assertThat(left).isEmpty();
        }
        cache.close();
    }

    @Test void withoutStorageOrWithTheCacheOffAnUploadIsNotPrepared() throws Exception {
        var cache = new CoachVideoCache(model, Duration.ofMinutes(20), clock, failures, "prod", Duration.ofMinutes(60));
        new CoachVideoWarmup(model, cache, null, null, MEASURED).uploaded(USER, "owned/video.mp4", "etag", "video/mp4");
        new CoachVideoWarmup(model, cache, storageWith("etag"), workDir(), MEASURED).uploaded(USER, " ", "etag", "video/mp4");
        assertThat(cache.sourceWarmingSize()).isZero();
        new CoachVideoWarmup(model, CoachVideoCache.NONE, storageWith("etag"), workDir(), MEASURED).uploaded(USER, "owned/video.mp4", "etag", "video/mp4");
        new CoachVideoWarmup(null, cache, storageWith("etag"), workDir(), MEASURED).uploaded(USER, "owned/video.mp4", "etag", "video/mp4");
        assertThat(cache.sourceWarmingSize()).isZero();
        cache.close();
    }

    @Test
    void warmStartsLayerOneForAssignedPracticeEvenWithoutVideoCache() throws Exception {
        var started = new java.util.concurrent.atomic.AtomicReference<UUID>();
        try (var layer = new CoachLayerOne((v, m, sc, p, u) -> { started.set(p); return "## 1층 관찰"; }, 100, null, CoachPro.NONE)) {
            UUID practice = UUID.randomUUID();
            new CoachVideoWarmup(null, CoachVideoCache.NONE, null, null, MEASURED, CoachVideoUpload.PROCESSING, layer)
                    .warm(context(practice), original());
            for (int i = 0; i < 100 && layer.ready(practice).isEmpty(); i++) Thread.sleep(10);
            org.assertj.core.api.Assertions.assertThat(started.get()).isEqualTo(practice);
            org.assertj.core.api.Assertions.assertThat(layer.ready(practice)).isEqualTo("## 1층 관찰");
        }
    }
}
