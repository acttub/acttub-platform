package com.acttub.actingapi.reading.reading;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import com.acttub.actingapi.integration.document.DocumentText;
import com.acttub.actingapi.integration.document.HwpSamples;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.reading.reading.ScriptUploadJpaRepository.Upload;
import com.acttub.actingapi.reading.reading.ScriptUploads.Reserved;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScriptUploadServiceTest {
    private static final UUID USER = UUID.randomUUID();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-06T03:00:00Z"), ZoneOffset.UTC);
    private final CountDownLatch release = new CountDownLatch(1);
    @TempDir
    Path dir;

    @Test
    @DisplayName("reading.script 원본: 받기·뽑기가 시간 상한을 넘으면 422 script_file_unreadable, 끊긴 일이 자리를 쥔 동안 다음 읽기는 자리를 기다리다 429 script_upload_busy")
    void readsAreBoundedInTimeAndConcurrency() {
        Uploads uploads = new Uploads();
        ScriptUploadService service = service(uploads, new StuckStorage(),
                new ScriptUploadService.ReadLimits(1, Duration.ofMillis(200), Duration.ofMillis(300)));

        long started = System.nanoTime();
        ApiException slow = catchThrowableOfType(ApiException.class, () -> service.read(USER, UUID.randomUUID()));
        assertThat(slow.status()).isEqualTo(422);
        assertThat(slow.getMessage()).isEqualTo("script_file_unreadable");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        assertThat(uploads.failures).as("끊긴 읽기도 이유를 남기고 1년 보관을 청한다(동의는 저장소가 본다)")
                .containsExactly("timeout until 2027-10-06T03:00:00Z");

        for (UUID user : List.of(USER, UUID.randomUUID())) {
            ApiException busy = catchThrowableOfType(ApiException.class, () -> service.read(user, UUID.randomUUID()));
            assertThat(busy.status()).isEqualTo(429);
            assertThat(busy.getMessage()).isEqualTo("script_upload_busy");
        }
        release.countDown();
    }

    @Test
    @DisplayName("reading.script 원본: 서버에 자리가 남아도 한 사람은 한 번에 하나만 읽는다. 다른 사람은 그동안에도 읽는다")
    void onePersonReadsOneFileAtATime() throws Exception {
        CountDownLatch reading = new CountDownLatch(1);
        Uploads uploads = new Uploads();
        ScriptUploadService service = service(uploads, new ReadyStorage(key -> {
            if (key.contains(USER.toString())) {
                reading.countDown();
                release.await();
            }
            return key.getBytes(UTF_8);
        }), new ScriptUploadService.ReadLimits(2, Duration.ofMillis(200), Duration.ofSeconds(10)));
        Thread first = Thread.ofVirtual().start(() -> service.read(USER, UUID.randomUUID()));
        reading.await();

        assertThat(refusal(service)).isEqualTo("429 script_upload_busy");
        service.read(UUID.randomUUID(), UUID.randomUUID());
        assertThat(uploads.saved).hasSize(1);

        release.countDown();
        first.join();
        service.read(USER, UUID.randomUUID());
        assertThat(uploads.saved).hasSize(3);
    }

    @Test
    @DisplayName("reading.script 원본: 읽지 못한 원본은 파일을 다시 받지 않고 그때와 같은 422 로 답한다. 원문 한도를 넘은 원본도 이유를 남기되 오래 두지 않는다")
    void aFailedFileIsNotReadAgain() {
        AtomicInteger downloads = new AtomicInteger();
        Uploads uploads = new Uploads();
        ScriptUploadService service = service(uploads, new ReadyStorage(key -> {
            downloads.incrementAndGet();
            return "가".repeat(100_001).getBytes(UTF_8);
        }), new ScriptUploadService.ReadLimits(1, Duration.ofSeconds(1), Duration.ofSeconds(10)));

        assertThat(refusal(service)).isEqualTo("422 script_too_long");
        assertThat(uploads.failures).containsExactly("script_too_long until null");
        uploads.failure = "script_too_long";
        assertThat(refusal(service)).isEqualTo("422 script_too_long");
        uploads.failure = "timeout";
        assertThat(refusal(service)).isEqualTo("422 script_file_unreadable");
        assertThat(downloads).hasValue(1);
    }

    @Test
    @DisplayName("reading.script 원본: 하루에 받을 올릴 자리를 다 썼으면 429 script_split_daily_limit, 닫힌 계정이면 403 이고 올릴 주소를 내지 않는다")
    void reserveIsRefusedOverTheDailyLimit() {
        Uploads uploads = new Uploads();
        ScriptImports imports = mock(ScriptImports.class);
        when(imports.consent(USER)).thenReturn("granted");
        ScriptUploadService service = new ScriptUploadService(uploads.rows, imports, new ReadyStorage(key -> new byte[0]), null, CLOCK,
                new ScriptUploadService.ReadLimits(1, Duration.ZERO, Duration.ZERO));

        uploads.reserved = ScriptUploads.Reserved.OVER_LIMIT;
        assertThatThrownBy(() -> service.reserve(USER, "대본.pdf", 10)).isInstanceOfSatisfying(ApiException.class,
                refused -> assertThat(refused.status()).isEqualTo(429)).hasMessage("script_split_daily_limit");
        uploads.reserved = ScriptUploads.Reserved.INACTIVE;
        assertThatThrownBy(() -> service.reserve(USER, "대본.pdf", 10)).isInstanceOfSatisfying(ApiException.class,
                refused -> assertThat(refused.status()).isEqualTo(403)).hasMessage("account_deactivated");
    }

    @Test
    @DisplayName("reading.script 원본: 정리는 더 지울 것이 없을 때까지 되풀이하되 한 번에 끝없이 돌지 않는다")
    void theSweepRepeatsUntilNothingIsLeft() {
        Uploads uploads = new Uploads();
        uploads.stale = 3;
        ScriptFileCleanup cleanup = mock(ScriptFileCleanup.class);
        ScriptUploadService service = new ScriptUploadService(uploads.rows, null, null, cleanup, CLOCK,
                new ScriptUploadService.ReadLimits(1, Duration.ZERO, Duration.ZERO));

        assertThat(service.sweepUnlinked()).isEqualTo(3);
        verify(cleanup, times(3)).attempt(anyList());
        uploads.stale = 1_000;
        assertThat(service.sweepUnlinked()).isEqualTo(40);
    }

    @Test
    @DisplayName("reading.script 원본: 뽑기가 끝나지 않는 hwp 는 일반 스레드에서 돌다 시간 상한에 끊기고, 그 자리에서 다음 파일을 읽는다")
    void aFileThatNeverEndsGivesItsSeatBack() throws Exception {
        Path endless = HwpSamples.endless(dir.resolve("endless.hwp"));
        List<byte[]> files = new CopyOnWriteArrayList<>(List.of(Files.readAllBytes(endless), "윤서\t추워.\n".getBytes(UTF_8)));
        Uploads uploads = new Uploads();
        ScriptUploadService service = service(uploads, new ReadyStorage(key -> files.removeFirst()),
                new ScriptUploadService.ReadLimits(1, Duration.ofSeconds(5), Duration.ofSeconds(2)));

        Thread request = Thread.ofVirtual().start(() -> uploads.refused.add(refusal(service)));
        // getAllStackTraces 는 일반 스레드만 돌려준다.
        await().atMost(Duration.ofSeconds(2)).until(() -> Thread.getAllStackTraces().values().stream()
                .anyMatch(stack -> Arrays.stream(stack).anyMatch(frame -> frame.getClassName().equals(DocumentText.class.getName()))));
        request.join();
        assertThat(uploads.refused).containsExactly("422 script_file_unreadable");
        assertThat(uploads.failures).containsExactly("timeout until 2027-10-06T03:00:00Z");

        service.read(USER, UUID.randomUUID());
        assertThat(uploads.saved).containsExactly("윤서\t추워.\n");
    }

    @Test
    @DisplayName("reading.script 원본: 저장소가 보내다 멈춘 받기는 시간 상한에 끊기고, 그 자리에서 다음 파일을 읽는다")
    void aStalledDownloadGivesItsSeatBack() throws Exception {
        try (ServerSocket silent = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            AtomicInteger downloads = new AtomicInteger();
            Uploads uploads = new Uploads();
            ScriptUploadService service = service(uploads, new ReadyStorage(key -> {
                if (downloads.getAndIncrement() > 0) return "윤서\t추워.\n".getBytes(UTF_8);
                try (Socket socket = new Socket(silent.getInetAddress(), silent.getLocalPort())) {
                    return socket.getInputStream().readAllBytes();
                }
            }), new ScriptUploadService.ReadLimits(1, Duration.ofSeconds(2), Duration.ofMillis(500)));

            assertThat(refusal(service)).isEqualTo("422 script_file_unreadable");
            service.read(USER, UUID.randomUUID());
            assertThat(uploads.saved).containsExactly("윤서\t추워.\n");
        }
    }

    @Test
    @DisplayName("reading.script 원본: 앞 읽기를 기다린 시간은 시간 상한에 들지 않는다 — 겹친 두 파일을 차례로 다 읽는다")
    void waitingForTheSeatDoesNotCountAgainstTheTimeLimit() throws Exception {
        Uploads uploads = new Uploads();
        AtomicInteger running = new AtomicInteger();
        List<Integer> together = new CopyOnWriteArrayList<>();
        ScriptUploadService service = service(uploads, new ReadyStorage(key -> {
            together.add(running.incrementAndGet());
            Thread.sleep(700);
            running.decrementAndGet();
            return key.getBytes(UTF_8);
        }), new ScriptUploadService.ReadLimits(1, Duration.ofSeconds(5), Duration.ofSeconds(1)));

        List<Thread> requests = Stream.generate(() -> Thread.ofVirtual().start(() -> service.read(USER, UUID.randomUUID())))
                .limit(2).toList();
        for (Thread request : requests) request.join();

        assertThat(uploads.saved).as("둘을 합치면 1.4초라 상한 1초를 넘지만 각자는 안 넘는다").hasSize(2);
        assertThat(uploads.failures).isEmpty();
        assertThat(together).as("한 번에 하나씩 돈다").containsExactly(1, 1);
    }

    @Test
    @DisplayName("reading.script 원본: 읽기가 시작하기도 전에 시간 상한에 끊겨도 자리를 돌려줘 다음 읽기가 429 가 되지 않는다")
    void aReadCancelledBeforeItStartsGivesItsSeatBack() {
        ScriptUploadService service = service(new Uploads(), new ReadyStorage(key -> {
            Thread.sleep(1000);
            return key.getBytes(UTF_8);
        }), new ScriptUploadService.ReadLimits(1, Duration.ofSeconds(1), Duration.ZERO));

        assertThat(Stream.generate(() -> refusal(service)).limit(50)).containsOnly("422 script_file_unreadable");
    }

    private static ScriptUploadService service(Uploads uploads, ScriptFileStorage storage, ScriptUploadService.ReadLimits limits) {
        return new ScriptUploadService(uploads.rows, null, storage, null, CLOCK, limits);
    }

    private static String refusal(ScriptUploadService service) {
        ApiException refused = catchThrowableOfType(ApiException.class, () -> service.read(USER, UUID.randomUUID()));
        return refused.status() + " " + refused.getMessage();
    }

    private record ReadyStorage(Contents contents) implements ScriptFileStorage {
        interface Contents {
            byte[] of(String objectKey) throws Exception;
        }

        @Override public void requireConfigured() {
        }

        @Override public String presignUpload(String objectKey, String contentType, long byteSize, int expiresInSeconds) {
            throw new UnsupportedOperationException();
        }

        @Override public Long size(String objectKey) {
            return 10L;
        }

        @Override public void download(String objectKey, Path destination) {
            try {
                Files.write(destination, contents.of(objectKey));
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        }
    }

    /** 끊어도(interrupt) 멈추지 않는 받기 — 자리를 계속 쥔다. */
    private final class StuckStorage implements ScriptFileStorage {
        @Override public void requireConfigured() {
        }

        @Override public String presignUpload(String objectKey, String contentType, long byteSize, int expiresInSeconds) {
            throw new UnsupportedOperationException();
        }

        @Override public Long size(String objectKey) {
            return 10L;
        }

        @Override public void download(String objectKey, Path destination) {
            while (release.getCount() > 0) {
                try {
                    release.await();
                } catch (InterruptedException ignored) {
                    // 일부러 끊김을 무시한다.
                }
            }
        }
    }

    private static final class Uploads {
        final ScriptUploads rows = mock(ScriptUploads.class);
        final List<String> failures = new CopyOnWriteArrayList<>();
        final List<String> saved = new CopyOnWriteArrayList<>();
        final List<String> refused = new CopyOnWriteArrayList<>();
        /** 앞서 읽지 못한 이유. */
        String failure;
        Reserved reserved;
        /** 정리가 지울 묶음의 수. */
        int stale;

        Uploads() {
            when(rows.reserve(any(), any(), any(), any(), anyLong(), any(), any())).thenAnswer(call -> reserved);
            when(rows.find(any(), any())).thenAnswer(call -> {
                UUID userId = call.getArgument(0);
                UUID uploadId = call.getArgument(1);
                return new Upload(uploadId, "reading-source/" + userId + "/" + uploadId, "대본.pdf", 10, null, failure, false, null);
            });
            doAnswer(call -> saved.add(call.getArgument(1))).when(rows).saveText(any(), any(), any());
            doAnswer(call -> failures.add(call.getArgument(1) + " until " + call.getArgument(2)))
                    .when(rows).recordFailure(any(), any(), any(), any());
            when(rows.sweepUnlinked(any(), any())).thenAnswer(call -> stale-- > 0 ? List.of(UUID.randomUUID()) : List.of());
        }
    }
}
