package com.acttub.actingapi.coaching.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

import com.acttub.actingapi.platform.ledger.LeaseOwnershipException;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.support.FakeObjectStorage;
import com.acttub.actingapi.support.RecordingFailureReporter;
import com.acttub.actingapi.integration.media.FaceMosaic;
import com.acttub.actingapi.integration.media.FaceMosaicRenderer;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.integration.observation.FileActiveTimeout;
import com.acttub.actingapi.integration.observation.ObservationPack;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;

class AnalysisWorkerTest {
    private static final Instant NOW = Instant.parse("2026-08-12T00:00:00Z");

    @Test
    void externalFailuresFailOrReleaseAndAreReported() {
        assertReportedTransition(
                new FileActiveTimeout("late"), "fail:gemini_timeout", FailureKind.EXTERNAL);
        assertReportedTransition(
                new RuntimeException(new TimeoutException("late")),
                "fail:gemini_timeout",
                FailureKind.EXTERNAL);
        assertReportedTransition(
                SdkClientException.builder().message("s3 down").build(),
                "release",
                FailureKind.EXTERNAL);
        assertReportedTransition(
                new ObjectETagMismatchError("changed"), "release", FailureKind.EXTERNAL);
    }

    /** 올리기가 끝날 때 서버가 받아 확인한 영상은 분석이 같은 파일을 다시 받지 않는다. */
    @Test
    void aVideoCheckedAtUploadIsCompletedWithoutDownloadingItAgain() {
        StoreCalls store = new StoreCalls(context());
        AnalysisResult checked = new AnalysisResult(new ObservationPack("", List.of(), List.of()), false, 7000);
        List<UUID> told = new ArrayList<>();
        AnalysisWorker worker = worker(store, new FakeObjectStorage(), new AnalysisProcessor() {
            @Override
            public AnalysisResult analyze(Path videoPath, AnalysisContext context) {
                throw new AssertionError("파일을 다시 받았다");
            }

            @Override
            public AnalysisResult checked(AnalysisContext context) {
                return checked;
            }
        }, (sessionId, userId) -> told.add(sessionId), new RecordingFailureReporter());

        assertThat(worker.runOnce(NOW)).isTrue();

        assertThat(store.transitions).containsExactly("claim", "complete");
        assertThat(store.result).isSameAs(checked);
        assertThat(told).containsExactly(store.context.sessionId());
    }

    @Test
    void unsupportedMediaFailsWithoutAReport() {
        assertUnreportedTransition(new UnsupportedMediaError("bad"), "fail:unsupported_media");
    }

    @Test
    void unclassifiedFailureReleasesForRetryAndIsReported() {
        assertReportedTransition(
                new IllegalStateException("unclassified"), "release", FailureKind.UNEXPECTED);
    }

    /** 서버가 꺼지며 끊긴 분석은 실패가 아니다 — 보고 없이 대기로 돌린다(SOMA-1332). 사유는 {@code WorkerShutdownReleaseIT} 가 본다. */
    @Test
    void anAnalysisCutOffByShutdownIsReleasedWithoutAReport() {
        assertUnreportedTransition(
                new IllegalStateException("model call was interrupted", new InterruptedException()), "release");
    }

    /** 저장소 읽기 시간 초과는 InterruptedIOException 이지만 배포 종료가 아니다 — 실패로 보고한다. */
    @Test
    void aReadTimeoutIsReportedNotTakenForAShutdown() {
        assertReportedTransition(
                SdkClientException.builder()
                        .message("read timed out")
                        .cause(new SocketTimeoutException("Read timed out"))
                        .build(),
                "release",
                FailureKind.EXTERNAL);
    }

    /**
     * 연결·호출 시간 초과는 SocketTimeoutException 이 아닌 InterruptedIOException 으로도 온다(저장소 클라이언트의
     * ConnectTimeoutException, OkHttp 의 호출 시한 "timeout") — 그것도 배포 종료가 아니다.
     */
    @Test
    void aConnectOrCallTimeoutIsReportedNotTakenForAShutdown() {
        assertReportedTransition(
                SdkClientException.builder()
                        .message("connect timed out")
                        .cause(new InterruptedIOException("timeout"))
                        .build(),
                "release",
                FailureKind.EXTERNAL);
    }

    /** 인터럽트된 스레드에 연결을 내주지 않는 DB 풀에서도 끊긴 분석은 반납된다. 반납 뒤 인터럽트 표시는 되살아 있다. */
    @Test
    void aShutdownReleaseReachesAStoreThatRefusesInterruptedThreads() {
        StoreCalls store = new StoreCalls(context());
        store.refuseInterrupted = true;
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        AnalysisWorker worker = worker(store, (path, context) -> {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("model call was interrupted", new InterruptedException());
        }, reporter);
        boolean interruptedAfter;
        try {
            assertThat(worker.runOnce(NOW)).isTrue();
        } finally {
            interruptedAfter = Thread.interrupted();
        }
        assertThat(interruptedAfter).isTrue();
        assertThat(store.transitions).containsExactly("claim", "release");
        assertThat(reporter.reports()).isEmpty();
    }

    @Test
    void leaseOwnershipLossAfterAnalysisDoesNotAttemptFailureOrRelease() {
        StoreCalls store = new StoreCalls(context());
        LeaseOwnershipException leaseLoss = new LeaseOwnershipException("stolen");
        store.completeFailure = leaseLoss;
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        AnalysisWorker worker = worker(
                store,
                (path, context) -> new AnalysisResult(
                        new ObservationPack("", List.of(), List.of()), false, 1000),
                reporter);

        assertThat(worker.runOnce(NOW)).isTrue();

        assertThat(store.transitions).containsExactly("claim", "complete");
        assertThat(reporter.reports()).singleElement().satisfies(report -> {
            assertThat(report.failure()).isSameAs(leaseLoss);
            assertThat(report.context())
                    .isEqualTo("AnalysisWorker.complete operation_id=" + store.operationId);
        });
    }

    @Test
    void leaseOwnershipLossWhileFailingOrReleasingIsReported() {
        StoreCalls failing = new StoreCalls(context());
        failing.failFailure = new LeaseOwnershipException("fail stolen");
        RecordingFailureReporter failReporter = new RecordingFailureReporter();
        worker(
                failing,
                (path, context) -> { throw new FileActiveTimeout("late"); },
                failReporter).runOnce(NOW);

        assertThat(failReporter.reports())
                .extracting(RecordingFailureReporter.Report::context)
                .containsExactly(
                        "AnalysisWorker.analysis operation_id=" + failing.operationId,
                        "AnalysisWorker.fail operation_id=" + failing.operationId);

        StoreCalls releasing = new StoreCalls(context());
        releasing.releaseFailure = new LeaseOwnershipException("release stolen");
        RecordingFailureReporter releaseReporter = new RecordingFailureReporter();
        worker(
                releasing,
                (path, context) -> { throw new IllegalStateException("retry"); },
                releaseReporter).runOnce(NOW);

        assertThat(releaseReporter.reports())
                .extracting(RecordingFailureReporter.Report::context)
                .containsExactly(
                        "AnalysisWorker.analysis operation_id=" + releasing.operationId,
                        "AnalysisWorker.release operation_id=" + releasing.operationId);
    }

    @Test
    void completionNotificationCarriesTheSessionAndItsOwner() {
        AnalysisContext context = context();
        StoreCalls store = new StoreCalls(context);
        List<UUID> heard = new ArrayList<>();
        AnalysisWorker worker = new AnalysisWorker(
                store.database,
                storage(),
                path -> 1000,
                (path, analysed) -> new AnalysisResult(new ObservationPack("", List.of(), List.of()), false, 1000),
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofSeconds(1800),
                (sessionId, userId) -> {
                    heard.add(sessionId);
                    heard.add(userId);
                },
                new RecordingFailureReporter());

        assertThat(worker.runOnce(NOW)).isTrue();
        assertThat(heard).containsExactly(context.sessionId(), context.userId());
    }

    @Test
    void completionNotificationFailureIsReportedWithoutChangingTheCompletedOperation() {
        StoreCalls store = new StoreCalls(context());
        RuntimeException pushFailure = new RuntimeException(new ConnectException("expo down"));
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        AnalysisWorker worker = new AnalysisWorker(
                store.database,
                storage(),
                path -> 1000,
                (path, context) -> new AnalysisResult(
                        new ObservationPack("", List.of(), List.of()), false, 1000),
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofSeconds(1800),
                (sessionId, userId) -> { throw pushFailure; },
                reporter);

        assertThat(worker.runOnce(NOW)).isTrue();

        assertThat(store.transitions).containsExactly("claim", "complete");
        assertThat(reporter.reports()).singleElement().satisfies(report -> {
            assertThat(report.failure()).isSameAs(pushFailure);
            assertThat(report.kind()).isEqualTo(FailureKind.EXTERNAL);
            assertThat(report.context()).isEqualTo(
                    "AnalysisWorker.completionNotification operation_id=" + store.operationId);
        });
    }

    @Test
    void missingPracticeAndNonVideoFailForDifferentReasonsWhileEmptyQueueIsNotProcessed() {
        StoreCalls missing = new StoreCalls(null);
        RecordingFailureReporter missingReporter = new RecordingFailureReporter();
        assertThat(worker(missing, (path, context) -> null, missingReporter).runOnce(NOW)).isTrue();
        assertThat(missing.transitions).containsExactly("claim", "fail:practice_not_found");
        assertThat(missingReporter.reports()).isEmpty();

        AnalysisContext nonVideo = new AnalysisContext(
                UUID.randomUUID(), UUID.randomUUID(), "object.bin", "application/octet-stream",
                "etag", 1, "s", "c", "g", "그 외", null, "legacy", UUID.randomUUID());
        StoreCalls invalid = new StoreCalls(nonVideo);
        RecordingFailureReporter invalidReporter = new RecordingFailureReporter();
        assertThat(worker(invalid, (path, context) -> null, invalidReporter).runOnce(NOW)).isTrue();
        assertThat(invalid.transitions).containsExactly("claim", "fail:unsupported_media");
        assertThat(invalidReporter.reports()).isEmpty();

        StoreCalls idle = new StoreCalls(context());
        idle.operationId = null;
        assertThat(worker(idle, (path, context) -> null).runOnce(NOW)).isFalse();
        assertThat(idle.transitions).containsExactly("claim");
    }

    private static void assertReportedTransition(
            RuntimeException failure,
            String expected,
            FailureKind expectedKind) {
        StoreCalls store = new StoreCalls(context());
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        AnalysisWorker worker = worker(store, (path, context) -> { throw failure; }, reporter);
        assertThat(worker.runOnce(NOW)).isTrue();
        assertThat(store.transitions).containsExactly("claim", expected);
        assertThat(reporter.reports()).singleElement().satisfies(report -> {
            assertThat(report.failure()).isSameAs(failure);
            assertThat(report.kind()).isEqualTo(expectedKind);
            assertThat(report.context())
                    .isEqualTo("AnalysisWorker.analysis operation_id=" + store.operationId);
        });
    }

    private static void assertUnreportedTransition(RuntimeException failure, String expected) {
        StoreCalls store = new StoreCalls(context());
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        AnalysisWorker worker = worker(store, (path, context) -> { throw failure; }, reporter);
        assertThat(worker.runOnce(NOW)).isTrue();
        assertThat(store.transitions).containsExactly("claim", expected);
        assertThat(reporter.reports()).isEmpty();
    }

    /** 얼굴 가리기 회차(practice.start): 분석기는 원본이 아니라 가린 사본을 받고, 사본과 원본 임시 파일은 모두 지운다. */
    @Test
    void aFaceMosaicPracticeIsAnalysedFromTheMaskedCopyOnly() {
        StoreCalls store = new StoreCalls(faceMosaicContext());
        var seen = new ArrayList<String>();
        var paths = new ArrayList<Path>();
        var mosaic = new com.acttub.actingapi.integration.media.FaceMosaic() {
            @Override public boolean available() { return true; }
            @Override public Path render(Path source) throws Exception {
                paths.add(source);
                Path out = Files.createTempFile(source.toAbsolutePath().getParent(), "masked-", ".mp4");
                Files.writeString(out, "masked " + Files.readString(source));
                return out;
            }
        };
        AnalysisWorker worker = worker(store, (path, context) -> {
            try {
                seen.add(Files.readString(path));
            } catch (java.io.IOException failure) {
                throw new IllegalStateException(failure);
            }
            paths.add(path);
            return new AnalysisResult(new ObservationPack("", List.of(), List.of()), false, 1000);
        }).withFaceMosaic(mosaic);

        assertThat(worker.runOnce(NOW)).isTrue();

        assertThat(store.transitions).containsExactly("claim", "complete");
        assertThat(seen).containsExactly("masked video");
        assertThat(paths).hasSize(2).allSatisfy(path -> assertThat(path).doesNotExist());
    }

    @Test
    void aFaceMosaicPracticeWithNoFaceIsAnalyzedFromTheOriginal() {
        StoreCalls store = new StoreCalls(faceMosaicContext());
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        var mosaic = new com.acttub.actingapi.integration.media.FaceMosaic() {
            @Override public boolean available() { return true; }
            @Override public Path render(Path source) throws Exception {
                throw new com.acttub.actingapi.integration.media.FaceMosaicRenderer.NoFaceFound();
            }
        };
        List<Path> paths = new ArrayList<>();
        AnalysisWorker worker = worker(store, (path, context) -> {
            paths.add(path);
            return new AnalysisResult(new ObservationPack("", List.of(), List.of()), false, 1000);
        }, reporter).withFaceMosaic(mosaic);

        assertThat(worker.runOnce(NOW)).isTrue();

        // 얼굴이 아예 없으면 가릴 것이 없으니 원본으로 분석을 마친다(10/23 결정).
        assertThat(store.transitions).containsExactly("claim", "complete");
        assertThat(paths).hasSize(1);
        assertThat(reporter.reports()).isEmpty();
    }

    @Test
    void aFaceMosaicPracticeWithoutARendererFailsClosedAndIsReported() {
        StoreCalls store = new StoreCalls(faceMosaicContext());
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        AnalysisWorker worker = worker(store, (path, context) -> {
            throw new AssertionError("the analyzer must not see the original");
        }, reporter);

        assertThat(worker.runOnce(NOW)).isTrue();

        assertThat(store.transitions).containsExactly("claim", "fail:" + AnalysisWorker.FACE_MOSAIC_UNAVAILABLE);
        assertThat(reporter.reports()).singleElement().satisfies(report ->
                assertThat(report.context()).startsWith("AnalysisWorker.faceMosaic"));
    }

    @Test
    void aFaceMosaicPastItsTimeLimitIsClosedInsteadOfRetried() {
        StoreCalls store = new StoreCalls(faceMosaicContext());
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        AnalysisWorker worker = worker(store, (path, context) -> {
            throw new AssertionError("the analyzer must not see the original");
        }, reporter).withFaceMosaic(new FaceMosaic() {
            @Override public boolean available() { return true; }
            @Override public Path render(Path source) throws Exception {
                throw new FaceMosaicRenderer.TimedOut(new java.io.IOException("killed"));
            }
        });

        assertThat(worker.runOnce(NOW)).isTrue();

        assertThat(store.transitions).containsExactly("claim", "fail:" + AnalysisWorker.FACE_MOSAIC_UNAVAILABLE);
        assertThat(reporter.reports()).hasSize(1);
    }

    @Test
    void aPracticeWithoutFaceMosaicNeverCallsTheRenderer() {
        StoreCalls store = new StoreCalls(context());
        var mosaic = new com.acttub.actingapi.integration.media.FaceMosaic() {
            @Override public boolean available() { return true; }
            @Override public Path render(Path source) { throw new AssertionError("not asked for a mosaic"); }
        };
        assertThat(worker(store, (path, context) -> new AnalysisResult(
                new ObservationPack("", List.of(), List.of()), false, 1000)).withFaceMosaic(mosaic).runOnce(NOW)).isTrue();
        assertThat(store.transitions).containsExactly("claim", "complete");
    }

    /** 재기는 얼굴 가리기·분석보다 먼저다. 쓸 수 없는 영상은 풀지도 보내지도 않는다. */
    @Test
    void anUnusableVideoIsClosedBeforeItIsMaskedOrAnalysed() {
        StoreCalls store = new StoreCalls(faceMosaicContext());
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        AnalysisWorker worker = new AnalysisWorker(store.database, storage(),
                path -> { throw new UnsupportedMediaError("video frame is too large"); },
                (path, context) -> { throw new AssertionError("must not be analysed"); },
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofSeconds(1800), null, reporter)
                .withFaceMosaic(new FaceMosaic() {
                    @Override public boolean available() { return true; }
                    @Override public Path render(Path source) { throw new AssertionError("must not be masked"); }
                });

        assertThat(worker.runOnce(NOW)).isTrue();

        assertThat(store.transitions).containsExactly("claim", "fail:unsupported_media");
        assertThat(reporter.reports()).isEmpty();
    }

    /** 재지 못한 것(시간 초과, 도구 없음)은 영상 탓이 아니라 다시 시도한다. */
    @Test
    void aFailedMeasurementIsRetriedAndReported() {
        StoreCalls store = new StoreCalls(faceMosaicContext());
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        AnalysisWorker worker = new AnalysisWorker(store.database, storage(),
                path -> { throw new IllegalStateException("video probe failed"); },
                (path, context) -> { throw new AssertionError("must not be analysed"); },
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofSeconds(1800), null, reporter);

        assertThat(worker.runOnce(NOW)).isTrue();

        assertThat(store.transitions).containsExactly("claim", "release");
        assertThat(reporter.reports()).hasSize(1);
    }

    @Test
    void theAnalyserReceivesTheMeasuredDurationNotTheDeclaredOne() {
        StoreCalls store = new StoreCalls(faceMosaicContext());
        List<Integer> durations = new ArrayList<>();
        AnalysisWorker worker = new AnalysisWorker(store.database, storage(), path -> 42_000,
                (path, context) -> {
                    durations.add(context.durationMs());
                    return new AnalysisResult(new ObservationPack("", List.of(), List.of()), false, context.durationMs());
                },
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofSeconds(1800), null, new RecordingFailureReporter())
                .withFaceMosaic(new FaceMosaic() {
                    @Override public boolean available() { return true; }
                    @Override public Path render(Path source) throws Exception { throw new FaceMosaicRenderer.NoFaceFound(); }
                });

        assertThat(worker.runOnce(NOW)).isTrue();

        assertThat(durations).containsExactly(42_000);
    }

    private static AnalysisContext faceMosaicContext() {
        return new AnalysisContext(
                UUID.randomUUID(), UUID.randomUUID(), "users/u/uploads/take.mp4", "video/mp4",
                "etag", 1, "s", "c", "g", "분석", null, "three_layers_v1", UUID.randomUUID(), true);
    }

    /** 이 테스트의 회차들이 가리키는 영상이 모두 올라가 있는 저장소. */
    private static FakeObjectStorage storage() {
        FakeObjectStorage storage = new FakeObjectStorage();
        for (String key : List.of("users/u/uploads/take.mp4", "object.bin")) {
            storage.put(key, "video".getBytes(StandardCharsets.UTF_8));
            storage.etags.put(key, "etag");
        }
        return storage;
    }

    private static AnalysisWorker worker(StoreCalls store, AnalysisProcessor analyzer) {
        return worker(store, analyzer, new RecordingFailureReporter());
    }

    private static AnalysisWorker worker(
            StoreCalls store,
            AnalysisProcessor analyzer,
            RecordingFailureReporter reporter) {
        return worker(store, storage(), analyzer, null, reporter);
    }

    private static AnalysisWorker worker(
            StoreCalls store,
            ObjectStorage storage,
            AnalysisProcessor analyzer,
            AnalysisCompletionListener completionListener,
            RecordingFailureReporter reporter) {
        return new AnalysisWorker(
                store.database,
                storage,
                path -> 1000,
                analyzer,
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofSeconds(1800),
                completionListener,
                reporter);
    }

    private static AnalysisContext context() {
        UUID operation = UUID.randomUUID();
        return new AnalysisContext(
                operation, UUID.randomUUID(), "users/u/uploads/take.mp4", "video/mp4",
                "etag", 1, "s", "c", "g", "분석", null, "legacy", UUID.randomUUID());
    }

    private static final class StoreCalls {
        private final PracticeAnalysisStore database = mock(PracticeAnalysisStore.class);
        private UUID operationId;
        private final AnalysisContext context;
        private final List<String> transitions = new ArrayList<>();
        private RuntimeException completeFailure;
        private AnalysisResult result;
        private RuntimeException failFailure;
        private RuntimeException releaseFailure;
        private boolean refuseInterrupted;

        private StoreCalls(AnalysisContext context) {
            this.context = context;
            operationId = context == null ? UUID.randomUUID() : context.operationId();
            when(database.claimNext(any(), any(), any())).thenAnswer(call -> {
                transitions.add("claim");
                return operationId;
            });
            when(database.getContext(any())).thenReturn(context);
            when(database.complete(any(), any(), any(), any(), any())).thenAnswer(call -> {
                transitions.add("complete");
                result = call.getArgument(2);
                if (completeFailure != null) throw completeFailure;
                return UUID.randomUUID();
            });
            when(database.fail(any(), any(), any(), any(), any())).thenAnswer(call -> {
                transitions.add("fail:" + call.getArgument(2));
                if (failFailure != null) throw failFailure;
                return true;
            });
            doAnswer(call -> {
                // Hikari는 쉬는 연결이 없으면 인터럽트된 스레드에 연결을 내주지 않는다.
                if (refuseInterrupted && Thread.currentThread().isInterrupted()) {
                    throw new IllegalStateException("Interrupted during connection acquisition");
                }
                transitions.add("release");
                if (releaseFailure != null) throw releaseFailure;
                return null;
            }).when(database).release(any(), any(), any(), any());
        }
    }
}
