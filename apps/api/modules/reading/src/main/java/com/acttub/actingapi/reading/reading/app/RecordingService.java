package com.acttub.actingapi.reading.reading.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.app.RecordingRepository.NewRecording;
import com.acttub.actingapi.reading.reading.app.RecordingRepository.Precheck;
import com.acttub.actingapi.reading.reading.app.RecordingRepository.Stored;
import com.acttub.actingapi.reading.reading.app.RecordingUploadMetrics.Stage;
import com.acttub.actingapi.reading.reading.app.SessionViews.RecordingView;
import com.acttub.actingapi.reading.reading.domain.RecordingRules;
import com.acttub.actingapi.integration.media.AudioTranscoder;
import com.acttub.actingapi.platform.web.ApiException;

/**
 * 줄 단위 녹음의 규칙 — 검사·변환·저장을 한 요청으로 받고, 줄마다 다시 듣게 하고, 지운다 (reading.recording, ADR-031).
 *
 * <p>서버가 음성을 건드리는 유일한 일은 형식 변환이다: m4a(AAC)가 아니면 ffmpeg 로 바꿔 저장하고 내용은 읽지 않는다.
 * 올리기는 회차의 진행 상태와 분리된다 — completed 회차에도 소유권·줄·한도 검사를 통과하면 받는다.
 *
 * <p>순서: 한도(크기·기기가 적은 길이) → 잠그지 않는 사전 확인(회차·줄·재전송·시도 번호) → m4a 의 실제 길이나 변환 → 객체 올림 → 회차 행을 잠근 최종
 * 저장(총량 포함). 최종 저장이 거절하면 방금 올린 객체는 장부가 지운다(apps/api/CONTRACT.md §5-4 — 바깥 호출은
 * 트랜잭션 밖이다). 여기서 거절하는 것은 규칙이고 본문은 사유 코드 하나다: {@code recording_too_long}·{@code recording_empty}·
 * {@code recording_quota}·{@code invalid_line}·{@code session_not_found}·{@code recording_not_found}, 변환 실패는
 * 503 {@code audio_conversion_failed}.
 */
public class RecordingService {
    private static final java.util.logging.Logger LOGGER =
            java.util.logging.Logger.getLogger(RecordingService.class.getName());

    private final RecordingRepository recordings;
    private final RecordingStorage storage;
    private final AudioTranscoder transcoder;
    private final RecordingPlayback playback;
    private final ReadingRecordingCleanup cleanup;
    private final Clock clock;
    private final RetranscribeRepository retranscribe;
    private final RetranscribeSettings retranscribeSettings;
    private final RecordingUploadMetrics metrics;

    /**
     * @param retranscribe 기기 음성 인식이 빈 결과를 낸 녹음을 서버가 뒤에서 다시 받아쓰는 큐. {@code null} 이거나 꺼져
     *        있으면 줄 세우지 않는다
     * @param metrics 올리기 한 요청의 단계별 시간
     */
    public RecordingService(
            RecordingRepository recordings,
            RecordingStorage storage,
            AudioTranscoder transcoder,
            RecordingPlayback playback,
            ReadingRecordingCleanup cleanup,
            Clock clock,
            RetranscribeRepository retranscribe,
            RetranscribeSettings retranscribeSettings,
            RecordingUploadMetrics metrics) {
        this.recordings = recordings;
        this.storage = storage;
        this.transcoder = transcoder;
        this.playback = playback;
        this.cleanup = cleanup;
        this.clock = clock;
        this.retranscribe = retranscribe;
        this.retranscribeSettings = retranscribeSettings;
        this.metrics = metrics;
    }

    /**
     * @param upload 이미 임시 파일에 받아 둔 녹음. 파일은 부르는 쪽이 지운다
     * @return 만들었거나 대체했으면 {@code created=true}(201), 같은 요청 id 의 재전송이거나 더 작은 시도 번호면
     *         {@code created=false} 와 현재 값(200)
     */
    public Uploaded upload(UUID userId, boolean guest, UUID sessionId, Upload upload) {
        if (upload.fileSize() > RecordingRules.FILE_MAX_BYTES || upload.durationMs() > RecordingRules.DURATION_MAX_MS) {
            throw tooLong();
        }
        boolean otherFormat = RecordingUploadMetrics.transcodes(upload.contentType());
        Precheck precheck = metrics.time(Stage.PRECHECK, otherFormat, () ->
                recordings.precheck(userId, sessionId, upload.lineId(), upload.requestId(), upload.attemptNo()));
        switch (precheck.outcome()) {
            case NOT_FOUND -> throw sessionNotFound();
            case INVALID_LINE -> throw invalidLine();
            case REPLAYED, IGNORED -> {
                return new Uploaded(playback.decorate(precheck.current()), false);
            }
            default -> { }
        }
        storage.requireConfigured();
        String objectKey = RecordingRules.objectKey(userId, sessionId, upload.lineId(), upload.requestId());
        Path stored = null;
        try {
            // 길이를 읽지 못한 m4a 는 변환하는 녹음으로 다룬다 — 한도까지만 담기고, 열 수 없는 파일이면 같은 503 이다.
            boolean transcodes = otherFormat || !measured(upload);
            stored = transcodes ? metrics.time(Stage.TRANSCODE, true, () -> transcode(upload.file())) : upload.file();
            long byteSize = Files.size(stored);
            requireSound(byteSize);
            Path uploading = stored;
            metrics.time(Stage.STORAGE, transcodes, () ->
                    storage.upload(objectKey, RecordingRules.STORED_CONTENT_TYPE, uploading));
            Stored result = metrics.time(Stage.STORE, transcodes, () -> recordings.store(userId, sessionId, new NewRecording(
                    upload.requestId(),
                    upload.lineId(),
                    upload.attemptNo(),
                    objectKey,
                    RecordingRules.STORED_CONTENT_TYPE,
                    byteSize,
                    upload.durationMs(),
                    upload.transcript(),
                    upload.transcriptSource()), RecordingRules.quotaBytes(guest), clock.instant()));
            // 거절·대체·재전송으로 남은 객체는 장부에 있다 — 커밋 뒤에 바로 한 번 시도한다.
            cleanup.attempt(result.cleanupOperationIds());
            return switch (result.outcome()) {
                case NOT_FOUND -> throw sessionNotFound();
                case INVALID_LINE -> throw invalidLine();
                case QUOTA -> throw new ApiException(422, "recording_quota");
                case REPLAYED, IGNORED -> new Uploaded(playback.decorate(result.recording()), false);
                case CREATED, REPLACED -> {
                    enqueueRetranscribe(result.recording(), transcodes);
                    yield new Uploaded(playback.decorate(result.recording()), true);
                }
            };
        } catch (IOException failure) {
            throw new IllegalStateException("could not read the recording", failure);
        } finally {
            if (stored != null && !stored.equals(upload.file())) {
                try {
                    Files.deleteIfExists(stored);
                } catch (IOException ignored) {
                    // 임시 파일은 다음 기동의 정리에 맡긴다.
                }
            }
        }
    }

    /**
     * 기기가 음성 인식을 켰는데(stt) 받아쓴 글이 없으면 서버가 뒤에서 다시 받아쓰게 줄 세운다. 응답은 기다리지 않는다 —
     * 줄 세우기가 실패해도 녹음 저장은 그대로 성공이다. 인식을 쓰지 않은 녹음(none)은 전사가 NULL 이어야 해서 건드리지 않는다.
     */
    private void enqueueRetranscribe(RecordingView recording, boolean transcodes) {
        if (retranscribe == null || retranscribeSettings == null || !retranscribeSettings.enabled() || recording == null) {
            return;
        }
        if (!"stt".equals(recording.transcriptSource())
                || (recording.transcript() != null && !recording.transcript().isBlank())) {
            return;
        }
        try {
            metrics.time(Stage.RETRANSCRIBE, transcodes, () ->
                    retranscribe.enqueue(recording.id(), recording.objectKey(), clock.instant()));
        } catch (RuntimeException failure) {
            LOGGER.warning("reading retranscribe enqueue failed: recording=" + recording.id() + " cause="
                    + failure.getClass().getSimpleName());
        }
    }

    /** 행과 객체를 지운다. 회차 진행·암기 상태는 그대로다. 객체 삭제는 장부가 커밋 뒤에 시도한다. */
    public void delete(UUID userId, UUID recordingId) {
        List<UUID> scheduled = recordings.delete(userId, recordingId, clock.instant());
        if (scheduled == null) {
            throw new ApiException(404, "recording_not_found");
        }
        cleanup.attempt(scheduled);
    }

    /**
     * ffmpeg 는 네트워크 의존이 아니라 External 이 아니고, 실패는 기기가 같은 요청 id 로 다시 시도한다. 행도 객체도
     * 만들지 않았다.
     */
    private Path transcode(Path source) {
        try {
            return transcoder.toM4a(source, Duration.ofMillis(RecordingRules.DURATION_MAX_MS));
        } catch (AudioTranscoder.TranscodeFailed failure) {
            throw ApiException.unexpected(503, "audio_conversion_failed", failure);
        }
    }

    /**
     * m4a 로 온 녹음의 길이를 파일에서 재 한도를 본다. 기기가 적은 길이는 파일과 다를 수 있다.
     *
     * @return 길이를 읽었는가
     */
    private static boolean measured(Upload upload) throws IOException {
        requireSound(upload.fileSize());
        Optional<Duration> length = M4aLength.read(upload.file());
        if (length.isPresent() && length.get().compareTo(Duration.ofMillis(RecordingRules.MEASURED_MAX_MS)) > 0) {
            throw tooLong();
        }
        return length.isPresent();
    }

    private static void requireSound(long byteSize) {
        if (byteSize < RecordingRules.STORED_MIN_BYTES) {
            throw new ApiException(422, "recording_empty");
        }
    }

    private static ApiException tooLong() {
        return new ApiException(422, "recording_too_long");
    }

    private static ApiException invalidLine() {
        return new ApiException(422, "invalid_line");
    }

    private static ApiException sessionNotFound() {
        return new ApiException(404, "session_not_found");
    }

    /**
     * 기기가 multipart 로 보낸 것.
     *
     * @param file 임시 파일. 부르는 쪽이 만들고 지운다
     * @param fileSize 올린 원본의 바이트 수(한도 기준)
     * @param transcriptSource {@code stt}·{@code none}. none 이면 {@code transcript} 는 {@code null}
     */
    public record Upload(
            UUID requestId,
            UUID lineId,
            int attemptNo,
            String contentType,
            Path file,
            long fileSize,
            int durationMs,
            String transcript,
            String transcriptSource) {
    }

    /** @param created 이번에 만들었거나 대체했으면 {@code true}, 재전송·작은 시도 번호면 {@code false} */
    public record Uploaded(RecordingView recording, boolean created) {
    }
}
