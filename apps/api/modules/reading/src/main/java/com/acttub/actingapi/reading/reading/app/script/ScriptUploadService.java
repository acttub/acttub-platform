package com.acttub.actingapi.reading.reading.app.script;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.acttub.actingapi.integration.document.DocumentText;
import com.acttub.actingapi.platform.schema.ScriptImportFailure;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.reading.reading.app.AccountSlots;
import com.acttub.actingapi.reading.reading.app.script.ScriptUploadRepository.Upload;
import com.acttub.actingapi.reading.reading.domain.script.ScriptFileRules;
import com.acttub.actingapi.reading.reading.domain.script.ScriptRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 대본 원본 파일 (reading.script 「원본 파일」). 세 단계다: <b>올릴 자리 받기 · (기기가) 올리기 · 읽기</b>. 읽기가 서버로
 * 받아 글자를 뽑아 두고, 나누기 요청({@link ScriptImportService})은 {@code upload_id} 로 그 글을 쓴다.
 *
 * <p>거절은 코드 하나다: 50MB 초과 {@code script_file_too_large}, 형식 밖·글자를 못 뽑음 {@code script_file_unreadable},
 * 뽑은 글이 원문 한도를 넘음 {@code script_too_long}, 아직 안 올라옴·안 읽음 {@code script_upload_not_ready}, 이미 대본이 됨
 * {@code script_upload_used}, 읽기 자리가 참 {@code script_upload_busy}(429), 하루에 받을 올릴 자리를 다 씀
 * {@code script_split_daily_limit}(429). 바깥 호출(저장소)은 트랜잭션 밖이다(CONTRACT §5-4).
 */
public class ScriptUploadService {
    private static final Logger log = LoggerFactory.getLogger(ScriptUploadService.class);
    /** 뽑은 글이 원문 한도를 넘은 원본에 남기는 이유. */
    private static final String TOO_LONG = ScriptImportFailure.SCRIPT_TOO_LONG.dbValue();
    /** 한 번의 정리가 저장소를 되풀이해 부르는 횟수. 저장소는 한 번에 500행까지 지운다. */
    private static final int SWEEP_ROUNDS = 40;

    private final ScriptUploadRepository uploads;
    private final ScriptImportRepository imports;
    private final ScriptFileStorage storage;
    private final ScriptFileCleanup cleanup;
    private final Clock clock;
    private final ReadLimits limits;
    /** 한 사람은 한 번에 하나만 읽는다. 서버의 자리를 기다리는 것도 하나라 한 사람이 줄을 다 채우지 못한다. */
    private final AccountSlots members = new AccountSlots(Integer.MAX_VALUE, 1);
    private final Semaphore reads;
    /**
     * 뽑기는 계산이라 가상 스레드에서 돌면 캐리어(CPU 1.5 인 서버에 둘)를 끝날 때까지 붙잡아 다른 요청이 밀린다. 크기를 자리 수와 같게
     * 둬 풀 안에 줄이 생기지 않는다 — 줄 선 시간이 {@link ReadLimits#timeout()} 에 들어가 멀쩡한 파일이 끊기는 일이 없다. 그래서
     * 받기도 이 스레드가 기다린다({@link #download}). 따로 닫지 않아 배포 종료를 늦추지 않는다.
     */
    private final ExecutorService executor;

    public ScriptUploadService(ScriptUploadRepository uploads, ScriptImportRepository imports, ScriptFileStorage storage,
            ScriptFileCleanup cleanup, Clock clock, ReadLimits limits) {
        this.uploads = uploads;
        this.imports = imports;
        this.storage = storage;
        this.cleanup = cleanup;
        this.clock = clock;
        this.limits = limits;
        this.reads = new Semaphore(limits.concurrency(), true);
        this.executor = Executors.newFixedThreadPool(limits.concurrency(),
                Thread.ofPlatform().daemon(true).name("script-upload-read-", 0).factory());
    }

    /** 올릴 자리. 나누기와 같은 동의가 있어야 한다 — 원본 보관도 그 문서가 알린다. */
    public NewUpload reserve(UUID userId, String fileName, long byteSize) {
        if (byteSize > ScriptFileRules.FILE_MAX_BYTES) {
            throw new ApiException(422, "script_file_too_large");
        }
        if (!ScriptFileRules.accepts(fileName)) {
            throw new ApiException(422, "script_file_unreadable");
        }
        if (!"granted".equals(imports.consent(userId))) {
            throw new ApiException(403, "script_split_consent_required");
        }
        storage.requireConfigured();
        Instant now = clock.instant();
        UUID uploadId = UUID.randomUUID();
        String objectKey = ScriptFileRules.objectKey(userId, uploadId);
        Instant expiresAt = now.plus(ScriptFileRules.UPLOAD_TTL);
        switch (uploads.reserve(userId, uploadId, objectKey, fileName, byteSize, expiresAt, now)) {
            case YES -> {
            }
            case OVER_LIMIT -> throw new ApiException(429, "script_split_daily_limit");
            case INACTIVE -> throw new ApiException(403, "account_deactivated");
        }
        String url = storage.presignUpload(objectKey, ScriptFileRules.CONTENT_TYPE, byteSize,
                Math.toIntExact(ScriptFileRules.UPLOAD_TTL.toSeconds()));
        return new NewUpload(uploadId, url, ScriptFileRules.CONTENT_TYPE, expiresAt);
    }

    public record NewUpload(UUID uploadId, String uploadUrl, String contentType, Instant expiresAt) {
    }

    /**
     * 올라온 파일을 받아 글자를 뽑아 둔다. 이미 읽었거나 대본에 연결된 원본은 다시 읽지 않고, 읽지 못한 원본은 그때와 같은 거절로
     * 답한다 — 고친 파일은 새 자리로 올린다. 읽기는 프로세스 전체에서 {@link ReadLimits#concurrency()} 개까지, 한 사람은 하나만
     * 동시에 돈다 — 자리를 {@link ReadLimits#queueWait()} 안에 못 얻으면 429 {@code script_upload_busy}, 받기와 뽑기가 {@link ReadLimits#timeout()} 을 넘기면 끊고 422 {@code script_file_unreadable} 이다.
     */
    public void read(UUID userId, UUID uploadId) {
        Upload upload = require(userId, uploadId);
        if (upload.rawText() != null || upload.linked()) {
            return;
        }
        if (upload.failure() != null) {
            throw TOO_LONG.equals(upload.failure())
                    ? new ApiException(422, "script_too_long") : new ApiException(422, "script_file_unreadable");
        }
        Long size = storage.size(upload.objectKey());
        if (size == null || size != upload.byteSize()) {
            throw new ApiException(422, "script_upload_not_ready");
        }
        if (!enter(userId)) {
            throw new ApiException(429, "script_upload_busy");
        }
        // 자리는 일이 실제로 끝날 때 돌려준다 — 시간이 넘어 응답을 먼저 보내도 끊긴 일이 멈추기 전에는 다른 읽기를 받지 않는다.
        // 일 안에서 돌려주면 시작하기 전에 취소된 일이 자리를 영영 쥔다.
        FutureTask<DocumentText.Extracted> work = new FutureTask<>(() -> extract(upload.objectKey()));
        executor.execute(() -> {
            try {
                work.run();
            } finally {
                reads.release();
                members.leave(userId, 1);
            }
        });
        DocumentText.Extracted extracted;
        try {
            extracted = work.get(limits.timeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException slow) {
            work.cancel(true);
            extracted = new DocumentText.Unreadable("timeout");
        } catch (InterruptedException interrupted) {
            work.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("script upload read interrupted", interrupted);
        } catch (ExecutionException failed) {
            throw failed.getCause() instanceof RuntimeException runtime ? runtime : new IllegalStateException(failed.getCause());
        }
        switch (extracted) {
            case DocumentText.Text text -> uploads.saveText(uploadId, text.value(), clock.instant());
            case DocumentText.TooLong tooLong -> {
                uploads.recordFailure(uploadId, TOO_LONG, null, clock.instant());
                throw new ApiException(422, "script_too_long");
            }
            case DocumentText.Unreadable unreadable -> {
                log.info("script upload {} unreadable: {}", uploadId, unreadable.cause());
                Instant now = clock.instant();
                uploads.recordFailure(uploadId, unreadable.cause(), now.plus(ScriptFileRules.FAILED_TTL), now);
                throw new ApiException(422, "script_file_unreadable");
            }
        }
    }

    /** 내 자리를 먼저, 서버의 자리를 그다음에 얻는다. */
    private boolean enter(UUID userId) {
        if (members.enter(userId, 1, limits.queueWait()) == 0) {
            return false;
        }
        boolean entered = false;
        try {
            entered = reads.tryAcquire(limits.queueWait().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            if (!entered) members.leave(userId, 1);
        }
        return entered;
    }

    /** 네트워크 읽기는 가상 스레드에서 한다 — 일반 스레드의 소켓 읽기는 끊어도 깨지 않아, 멈춘 받기가 시한 뒤에도 자리를 쥔다. */
    private void download(String objectKey, Path file) throws InterruptedException {
        try (ExecutorService network = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> download = network.submit(() -> storage.download(objectKey, file));
            try {
                download.get();
            } catch (InterruptedException stopped) {
                download.cancel(true);
                throw stopped;
            } catch (ExecutionException failed) {
                throw failed.getCause() instanceof RuntimeException runtime ? runtime : new IllegalStateException(failed.getCause());
            }
        }
    }

    private DocumentText.Extracted extract(String objectKey) throws InterruptedException {
        Path file = null;
        try {
            file = Files.createTempFile("script-upload-", ".bin");
            download(objectKey, file);
            DocumentText.Extracted extracted = DocumentText.read(file, ScriptRules.TEXT_MAX);
            return extracted instanceof DocumentText.Text text && ScriptRules.tooLong(text.value()) ? new DocumentText.TooLong() : extracted;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        } finally {
            deleteQuietly(file);
        }
    }

    /**
     * @param concurrency 프로세스 전체의 동시 읽기 수이자 읽기 스레드 수
     * @param queueWait 자리를 기다리는 시간
     * @param timeout 받기와 뽑기를 합친 시간
     */
    public record ReadLimits(int concurrency, Duration queueWait, Duration timeout) {
    }

    /**
     * 나누기 요청이 쓸, 읽어 둔 원본. 이미 대본이 된 원본도 그 글을 돌려줘 같은 글 판정(200 중복)과 재전송이 글 길과 같게 돈다. 다만 그 원본으로
     * 새 대본을 만들려는 요청({@code allowDuplicate}, 연결한 요청의 재전송이 아닌 것)은 422 {@code script_upload_used} 다 — 원본은
     * 대본 하나에만 연결된다.
     */
    Upload readyToSplit(UUID userId, UUID uploadId, UUID requestId, boolean allowDuplicate) {
        Upload upload = require(userId, uploadId);
        if (upload.linked() && allowDuplicate && !requestId.equals(upload.linkedRequestId())) {
            throw new ApiException(422, "script_upload_used");
        }
        if (upload.rawText() == null) {
            throw new ApiException(422, "script_upload_not_ready");
        }
        return upload;
    }

    /** 하루 지난 미연결 원본과 보관이 끝난 실패 원본을 지운다. 매시간 도는 일이 부른다. */
    public int sweepUnlinked() {
        Instant now = clock.instant();
        int scheduled = 0;
        for (int round = 0; round < SWEEP_ROUNDS; round++) {
            List<UUID> cleanups = uploads.sweepUnlinked(now.minus(ScriptFileRules.UNLINKED_TTL), now);
            if (cleanups.isEmpty()) break;
            cleanup.attempt(cleanups);
            scheduled += cleanups.size();
        }
        return scheduled;
    }

    private Upload require(UUID userId, UUID uploadId) {
        Upload upload = uploads.find(userId, uploadId);
        if (upload == null) {
            throw new ApiException(404, "script_upload_not_found");
        }
        return upload;
    }

    private static void deleteQuietly(Path file) {
        if (file == null) return;
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // 임시 디렉터리의 파일이라 남아도 OS 가 치운다.
        }
    }
}
