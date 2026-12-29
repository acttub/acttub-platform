package com.acttub.actingapi.coaching.coach.app;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;

import com.acttub.actingapi.integration.observation.DirectVideoModel;
import com.acttub.actingapi.integration.storage.ObjectStorage;

/**
 * 코치가 볼 영상을 받아 Gemini 에 올리는 한 곳(SOMA-780). 첫 질문이 직접 할 때, 미리 준비할 때, 미리 준비가 늦어 겹쳐 할 때가
 * 모두 여기를 쓴다. 올린 뒤 실패하면 올린 파일을 지우고 던진다 — 부르는 쪽은 돌려받은 영상만 책임진다.
 */
final class CoachVideoUpload {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(CoachVideoUpload.class);
    /** Gemini 가 올린 영상을 처리하기를 기다리는 한도. */
    static final Duration PROCESSING = Duration.ofSeconds(180);

    private final DirectVideoModel model;
    private final ObjectStorage storage;
    private final Duration processingWait;

    CoachVideoUpload(DirectVideoModel model, ObjectStorage storage, Duration processingWait) {
        this.model = model;
        this.storage = storage;
        this.processingWait = processingWait;
    }

    /**
     * 원본을 임시 파일로 받는다. 배우가 올린 뒤 바뀌었으면(etag 가 다르면) 던진다.
     *
     * @param dir 임시 파일을 둘 폴더. null 이면 기본 임시 폴더
     */
    Path download(String objectKey, String etag, Path dir, String prefix) {
        Path local;
        try {
            // 주인만 읽고 쓰게 만든다 — 공용 임시 폴더에 다른 사용자가 끼어들 수 없게.
            var ownerOnly = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
            local = dir == null ? Files.createTempFile(prefix, ".video", ownerOnly) : Files.createTempFile(dir, prefix, ".video", ownerOnly);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        try {
            var metadata = storage.downloadToPath(objectKey, local);
            if (etag != null && !etag.isBlank() && metadata != null && metadata.etag() != null
                    && !etag.replace("\"", "").equals(metadata.etag().replace("\"", ""))) {
                throw new IllegalStateException("original video changed after upload");
            }
            return local;
        } catch (RuntimeException failure) {
            deleteQuietly(local);
            throw failure;
        }
    }

    /**
     * 파일을 검사해 올리고 처리가 끝나기를 기다린다. 소리가 없거나 빈 영상이면 올리지 않고 검사 결과만 돌려준다 — 첫 질문이 그
     * 결과로 바로 안내한다. 기다리다 끊기면 null 이다. 파일은 어떻게 끝나든 지운다.
     */
    CoachVideoCache.Prepared prepare(Path file, String mimeType, String label, Timing timing) {
        timing.size(file);
        try {
            timing.started();
            DirectVideoModel.InputInspection inspection = model.inspect(file);
            timing.inspected();
            if (inspection != null && (inspection.unusableAudio() || inspection.emptyInput())) {
                timing.outcome = "blocked";
                return new CoachVideoCache.Prepared(inspection, null);
            }
            var uploaded = upload(file, mimeType, inspection, label, timing);
            timing.outcome = "ok";
            return new CoachVideoCache.Prepared(inspection, uploaded);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            timing.outcome = "interrupted";
            return null;
        } catch (RuntimeException failure) {
            timing.outcome = "failed:" + failure.getClass().getSimpleName();
            throw failure;
        } finally {
            deleteQuietly(file);
            timing.log();
        }
    }

    /** 올리고 처리가 끝나기를 기다린다. {@code inspection} 이 없으면 모델이 올리기 앞에서 직접 검사한다. */
    DirectVideoModel.Video upload(Path file, String mimeType, DirectVideoModel.InputInspection inspection, String label, Timing timing)
            throws InterruptedException {
        DirectVideoModel.Video uploaded = model.upload(file, mimeType, inspection, label);
        timing.uploaded();
        try {
            long deadline = System.nanoTime() + processingWait.toNanos();
            timing.polls++;
            while (!model.ready(uploaded)) {
                if (System.nanoTime() >= deadline) throw new IllegalStateException("video processing timed out");
                Thread.sleep(500);
                timing.polls++;
            }
            return uploaded;
        } catch (InterruptedException | RuntimeException failure) {
            try {
                model.delete(uploaded);
            } catch (RuntimeException ignored) {
                // 못 지운 파일은 Gemini 가 48시간 뒤 지우고, 이름표가 있으면 고아 청소가 먼저 지운다.
            }
            throw failure;
        }
    }

    /**
     * 준비 단계별 시간(10/27). 첫 질문의 warm_wait_ms 가 길 때 어느 단계(뒤에서 시작하기까지·내려받기·소리 검사·
     * Gemini 올리기·처리 대기)가 늦었는지 가른다. 값이 없는 단계는 -1. 로그만 남기고 동작은 바꾸지 않는다.
     */
    static final class Timing {
        private final String source;
        private final long requested;
        private long downloaded = -1;
        private long started = -1;
        private long inspected = -1;
        private long uploaded = -1;
        private long bytes = -1;
        int polls;
        String outcome = "unknown";

        Timing(String source) {
            this(source, System.nanoTime());
        }

        Timing(String source, long requested) {
            this.source = source;
            this.requested = requested;
        }

        void downloaded() { downloaded = System.nanoTime(); }
        void started() { started = System.nanoTime(); }
        void inspected() { inspected = System.nanoTime(); }
        void uploaded() { uploaded = System.nanoTime(); }

        void size(Path path) {
            try {
                bytes = Files.size(path);
            } catch (IOException | RuntimeException ignored) {
                bytes = -1;
            }
        }

        void log() {
            long end = System.nanoTime();
            try {
                // 올리기 끝 준비는 내려받기를 포함한다: 요청 → 내려받기 끝. 분석 작업 준비는 사본만 만들므로 -1.
                long download = downloaded < 0 ? -1 : ms(requested, downloaded);
                long queued = downloaded < 0 ? ms(requested, started) : -1;
                LOG.info("coach warm timing source={} outcome={} bytes={} total_ms={} queued_ms={} download_ms={} "
                                + "inspect_ms={} upload_ms={} processing_ms={} polls={}",
                        source, outcome, bytes, ms(requested, end), queued, download,
                        ms(started, inspected), ms(inspected, uploaded), ms(uploaded, uploaded < 0 ? -1 : end), polls);
            } catch (RuntimeException ignored) {
                // 시간 기록은 덤이다.
            }
        }

        private static long ms(long from, long to) {
            return from < 0 || to < 0 ? -1 : (to - from) / 1_000_000;
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 임시 파일 정리 실패는 코칭에 영향이 없다.
        }
    }
}
