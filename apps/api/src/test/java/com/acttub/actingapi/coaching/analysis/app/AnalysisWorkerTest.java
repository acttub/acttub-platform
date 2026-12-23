package com.acttub.actingapi.coaching.analysis.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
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
import com.acttub.actingapi.support.RecordingFailureReporter;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.integration.storage.StoredObjectMetadata;
import com.acttub.actingapi.integration.observation.FileActiveTimeout;
import com.acttub.actingapi.integration.observation.ObservationPack;
import com.acttub.actingapi.integration.observation.SummaryParseError;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;

class AnalysisWorkerTest {
    private static final Instant NOW = Instant.parse("2026-08-12T00:00:00Z");

    @Test
    void transcriptionFailureCompletesWithObservationAndReportsOriginalCause() {
        FakeStore store = new FakeStore(context());
        var failure = new SummaryParseError("transcription has no words");
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        var observations = new ObservationPack("장면", "0:01에 말한다", null, List.of(), List.of());
        var analyzer = new SummaryAnalyzer(
                (path, declared) -> 1000, path -> path,
                (path, mime, actor, practiceId, actorId) -> observations,
                (path, practiceId, actorId) -> { throw failure; }, reporter);

        assertThat(worker(store, analyzer, reporter).runOnce(NOW)).isTrue();

        assertThat(store.transitions).containsExactly("claim", "complete");
        assertThat(store.result.observationPack()).isEqualTo(observations);
        assertThat(store.result.observationPack().speech()).isNull();
        assertThat(reporter.reports()).singleElement().satisfies(report -> {
            assertThat(report.failure()).isSameAs(failure);
            assertThat(report.kind()).isEqualTo(FailureKind.EXTERNAL);
            assertThat(report.context()).isEqualTo(
                    "SummaryAnalyzer.speech operation_id=" + store.operationId);
        });
    }

    @Test
    void localAudioExtractionFailureIsUnexpectedAndStillCompletes() {
        FakeStore store = new FakeStore(context());
        var failure = new IllegalStateException("audio extraction failed", new java.io.IOException("ffmpeg absent"));
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        var analyzer = new SummaryAnalyzer(
                (path, declared) -> 1000, path -> path,
                (path, mime, actor, practiceId, actorId) -> new ObservationPack("", List.of(), List.of()),
                (path, practiceId, actorId) -> { throw failure; }, reporter);

        worker(store, analyzer, reporter).runOnce(NOW);

        assertThat(store.transitions).containsExactly("claim", "complete");
        assertThat(reporter.reports()).singleElement().satisfies(report -> {
            assertThat(report.failure()).isSameAs(failure);
            assertThat(report.kind()).isEqualTo(FailureKind.UNEXPECTED);
        });
    }

    @Test
    void externalFailuresFailOrReleaseAndAreReported() {
        assertReportedTransition(
                new FileActiveTimeout("late"), "fail:gemini_timeout", FailureKind.EXTERNAL);
        assertReportedTransition(
                new RuntimeException(new TimeoutException("late")),
                "fail:gemini_timeout",
                FailureKind.EXTERNAL);
        assertReportedTransition(
                new SummaryParseError("bad"), "fail:gemini_parse_error", FailureKind.EXTERNAL);
        assertReportedTransition(
                SdkClientException.builder().message("s3 down").build(),
                "release",
                FailureKind.EXTERNAL);
        assertReportedTransition(
                new ObjectETagMismatchError("changed"), "release", FailureKind.EXTERNAL);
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
        FakeStore store = new FakeStore(context());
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
        FakeStore store = new FakeStore(context());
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
        FakeStore failing = new FakeStore(context());
        failing.failFailure = new LeaseOwnershipException("fail stolen");
        RecordingFailureReporter failReporter = new RecordingFailureReporter();
        worker(
                failing,
                (path, context) -> { throw new SummaryParseError("bad"); },
                failReporter).runOnce(NOW);

        assertThat(failReporter.reports())
                .extracting(RecordingFailureReporter.Report::context)
                .containsExactly(
                        "AnalysisWorker.analysis operation_id=" + failing.operationId,
                        "AnalysisWorker.fail operation_id=" + failing.operationId);

        FakeStore releasing = new FakeStore(context());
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
        FakeStore store = new FakeStore(context);
        List<UUID> heard = new ArrayList<>();
        AnalysisWorker worker = new AnalysisWorker(
                store,
                new FakeStorage(),
                (path, analysed) -> new AnalysisResult(new ObservationPack("", List.of(), List.of()), false, 1000),
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofSeconds(1800),
                "gemini-2.5-flash",
                new AnalysisCompletionListener() {
                    @Override public void onAnalysisComplete(UUID sessionId) { throw new AssertionError("owner missing"); }
                    @Override public void onAnalysisComplete(UUID sessionId, UUID userId) {
                        heard.add(sessionId);
                        heard.add(userId);
                    }
                },
                new RecordingFailureReporter());

        assertThat(worker.runOnce(NOW)).isTrue();
        assertThat(heard).containsExactly(context.sessionId(), context.userId());
    }

    @Test
    void completionNotificationFailureIsReportedWithoutChangingTheCompletedOperation() {
        FakeStore store = new FakeStore(context());
        RuntimeException pushFailure = new RuntimeException(new ConnectException("expo down"));
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        AnalysisWorker worker = new AnalysisWorker(
                store,
                new FakeStorage(),
                (path, context) -> new AnalysisResult(
                        new ObservationPack("", List.of(), List.of()), false, 1000),
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofSeconds(1800),
                "gemini-2.5-flash",
                sessionId -> { throw pushFailure; },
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
    void missingContextAndNonVideoAreUnsupportedWhileEmptyQueueIsNotProcessed() {
        FakeStore missing = new FakeStore(null);
        RecordingFailureReporter missingReporter = new RecordingFailureReporter();
        assertThat(worker(missing, (path, context) -> null, missingReporter).runOnce(NOW)).isTrue();
        assertThat(missing.transitions).containsExactly("claim", "fail:unsupported_media");
        assertThat(missingReporter.reports()).isEmpty();

        AnalysisContext nonVideo = new AnalysisContext(
                UUID.randomUUID(), UUID.randomUUID(), "object.bin", "application/octet-stream",
                "etag", 1, "s", "c", "g", "그 외", null, "legacy", UUID.randomUUID());
        FakeStore invalid = new FakeStore(nonVideo);
        RecordingFailureReporter invalidReporter = new RecordingFailureReporter();
        assertThat(worker(invalid, (path, context) -> null, invalidReporter).runOnce(NOW)).isTrue();
        assertThat(invalid.transitions).containsExactly("claim", "fail:unsupported_media");
        assertThat(invalidReporter.reports()).isEmpty();

        FakeStore idle = new FakeStore(context());
        idle.operationId = null;
        assertThat(worker(idle, (path, context) -> null).runOnce(NOW)).isFalse();
        assertThat(idle.transitions).containsExactly("claim");
    }

    private static void assertReportedTransition(
            RuntimeException failure,
            String expected,
            FailureKind expectedKind) {
        FakeStore store = new FakeStore(context());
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
        FakeStore store = new FakeStore(context());
        RecordingFailureReporter reporter = new RecordingFailureReporter();
        AnalysisWorker worker = worker(store, (path, context) -> { throw failure; }, reporter);
        assertThat(worker.runOnce(NOW)).isTrue();
        assertThat(store.transitions).containsExactly("claim", expected);
        assertThat(reporter.reports()).isEmpty();
    }

    /** 얼굴 가리기 회차(practice.start): 분석기는 원본이 아니라 가린 사본을 받고, 사본과 원본 임시 파일은 모두 지운다. */
    @Test
    void aFaceMosaicPracticeIsAnalysedFromTheMaskedCopyOnly() {
        FakeStore store = new FakeStore(faceMosaicContext());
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
        FakeStore store = new FakeStore(faceMosaicContext());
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
        FakeStore store = new FakeStore(faceMosaicContext());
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
    void aPracticeWithoutFaceMosaicNeverCallsTheRenderer() {
        FakeStore store = new FakeStore(context());
        var mosaic = new com.acttub.actingapi.integration.media.FaceMosaic() {
            @Override public boolean available() { return true; }
            @Override public Path render(Path source) { throw new AssertionError("not asked for a mosaic"); }
        };
        assertThat(worker(store, (path, context) -> new AnalysisResult(
                new ObservationPack("", List.of(), List.of()), false, 1000)).withFaceMosaic(mosaic).runOnce(NOW)).isTrue();
        assertThat(store.transitions).containsExactly("claim", "complete");
    }

    private static AnalysisContext faceMosaicContext() {
        return new AnalysisContext(
                UUID.randomUUID(), UUID.randomUUID(), "users/u/uploads/take.mp4", "video/mp4",
                "etag", 1, "s", "c", "g", "분석", null, "three_layers_v1", UUID.randomUUID(), true);
    }

    private static AnalysisWorker worker(FakeStore store, AnalysisProcessor analyzer) {
        return worker(store, analyzer, new RecordingFailureReporter());
    }

    private static AnalysisWorker worker(
            FakeStore store,
            AnalysisProcessor analyzer,
            RecordingFailureReporter reporter) {
        return worker(store, new FakeStorage(), analyzer, null, reporter);
    }

    private static AnalysisWorker worker(
            FakeStore store,
            ObjectStorage storage,
            AnalysisProcessor analyzer,
            AnalysisCompletionListener completionListener,
            RecordingFailureReporter reporter) {
        return new AnalysisWorker(
                store,
                storage,
                analyzer,
                Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofSeconds(1800),
                "gemini-2.5-flash",
                completionListener,
                reporter);
    }

    private static AnalysisContext context() {
        UUID operation = UUID.randomUUID();
        return new AnalysisContext(
                operation, UUID.randomUUID(), "users/u/uploads/take.mp4", "video/mp4",
                "etag", 1, "s", "c", "g", "분석", null, "legacy", UUID.randomUUID());
    }

    private static final class FakeStore implements AnalysisStore {
        @Override
        public com.acttub.actingapi.platform.ledger.ExternalOperationExecution execution(UUID operation, UUID token) {
            return com.acttub.actingapi.platform.ledger.ExternalOperationExecution.unobserved();
        }

        private UUID operationId;
        private final AnalysisContext context;
        private final List<String> transitions = new ArrayList<>();
        private RuntimeException completeFailure;
        private AnalysisResult result;
        private RuntimeException failFailure;
        private RuntimeException releaseFailure;
        private boolean refuseInterrupted;

        private FakeStore(AnalysisContext context) {
            this.context = context;
            this.operationId = context == null ? UUID.randomUUID() : context.operationId();
        }

        @Override
        public UUID claimNext(UUID leaseToken, Duration leaseDuration, Instant now) {
            transitions.add("claim");
            return operationId;
        }

        @Override public AnalysisContext getContext(UUID ignored) { return context; }

        @Override
        public UUID complete(UUID operation, UUID token, AnalysisResult result, String model, Instant now) {
            transitions.add("complete");
            this.result = result;
            if (completeFailure != null) throw completeFailure;
            return UUID.randomUUID();
        }

        @Override
        public boolean fail(UUID operation, UUID token, String code, String classification, Instant now) {
            transitions.add("fail:" + code);
            if (failFailure != null) throw failFailure;
            return true;
        }

        @Override
        public void release(UUID operation, UUID token, String classification, Instant now) {
            if (refuseInterrupted && Thread.currentThread().isInterrupted()) {
                // Hikari 는 쉬는 연결이 없으면 인터럽트된 스레드에 연결을 내주지 않는다.
                throw new IllegalStateException("Interrupted during connection acquisition");
            }
            transitions.add("release");
            if (releaseFailure != null) throw releaseFailure;
        }

        @Override public int sweepMaxAttempts(Instant now) { return 0; }
    }

    private static final class FakeStorage implements ObjectStorage {
        @Override public void upload(String objectKey, String mimeType, java.nio.file.Path source) { }

        private RuntimeException deleteFailure;
        @Override public String presignUpload(String key, String mime, long size, int ttl) { return ""; }
        @Override public String presignPlayback(String key, int ttl) { return ""; }
        @Override public StoredObjectMetadata head(String key) { return null; }

        @Override
        public StoredObjectMetadata downloadToPath(String key, Path destination) {
            try {
                Files.writeString(destination, "video");
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
            return new StoredObjectMetadata(5, "video/mp4", "etag");
        }

        @Override
        public void delete(String key) {
            if (deleteFailure != null) throw deleteFailure;
        }
    }
}
