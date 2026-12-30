package com.acttub.actingapi.reading.reading.app;

import com.acttub.actingapi.reading.reading.app.RetranscribeRepository.Claimed;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * 기기 음성 인식이 빈 결과를 낸 리딩 줄 녹음을 서버가 뒤에서 다시 받아쓴다. 하나씩 임대로 집고, 내려받기·소리 재기·받아쓰기는
 * 트랜잭션 밖에서 한다.
 *
 * <p>순서: 녹음이 바뀌었으면 건너뜀(stale) → 너무 길면 건너뜀(too_long) → 1.5초보다 짧으면 건너뜀(too_short) → 하루 한도를 넘었으면 미룸 →
 * 내려받기 → 가장 큰 소리가 기준보다 작으면 모델에 보내지 않음(silent) → 받아쓰기 → 글이 없으면 empty, 있으면 녹음의 전사와
 * 대조를 채움(done). 리딩 진행·자동 넘김은 기기에서 이미 끝났으므로 여기서 늦어져도 배우는 기다리지 않는다.
 */
public class RetranscribeWorker {
    private static final Logger LOGGER = Logger.getLogger(RetranscribeWorker.class.getName());
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 한 사람의 녹음으로 하루에 모델을 부르는 최대 횟수. 넘은 녹음은 다음 날 받아쓴다 — 한 사람이 모두의 하루 한도와 줄을 다 쓰지 않게. */
    public static final int USER_DAILY_LIMIT = 300;
    /** 기기가 잰 길이와 파일의 길이가 조금 다른 것은 봐준다. */
    private static final Duration LENGTH_SLACK = Duration.ofMillis(500);

    private final RetranscribeRepository queue;
    private final PronunciationAudio storage;
    private final RetranscribeAudio audio;
    private final RetranscribeSettings settings;
    private final Clock clock;

    public RetranscribeWorker(RetranscribeRepository queue, PronunciationAudio storage, RetranscribeAudio audio,
            RetranscribeSettings settings, Clock clock) {
        this.queue = queue;
        this.storage = storage;
        this.audio = audio;
        this.settings = settings;
        this.clock = clock;
    }

    /** @return 하나를 집어 끝냈으면 {@code true}. 집을 것이 없거나, 하루 한도로 미뤘거나, 실패했으면 {@code false} */
    public boolean runOnce() {
        if (!settings.enabled()) {
            return false;
        }
        UUID token = UUID.randomUUID();
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        Claimed claimed = queue.claimNext(token, settings.lease(), settings.maxAttempts(), today, USER_DAILY_LIMIT, clock.instant());
        if (claimed == null) {
            return false;
        }
        if (!claimed.current()) {
            queue.finish(claimed.recordingId(), token, "stale", null, clock.instant());
            return true;
        }
        if (claimed.durationMs() != null && claimed.durationMs() > settings.maxDurationMs()) {
            queue.finish(claimed.recordingId(), token, "too_long", null, clock.instant());
            return true;
        }
        if (claimed.durationMs() != null && claimed.durationMs() < settings.minDurationMs()) {
            queue.finish(claimed.recordingId(), token, "too_short", null, clock.instant());
            return true;
        }
        if (queue.transcribedOn(today) >= settings.dailyLimit()) {
            queue.release(claimed.recordingId(), token, clock.instant());
            return false;
        }
        Path temp = null;
        Path wav = null;
        try {
            // 배우의 목소리라 주인만 읽고 쓰게 만든다.
            temp = Files.createTempFile("retranscribe-", ".m4a",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            storage.download(claimed.objectKey(), temp);
            Duration longest = Duration.ofMillis(settings.maxDurationMs());
            RetranscribeAudio.Sound sound = audio.extract(temp, longest.plus(LENGTH_SLACK).plus(LENGTH_SLACK));
            wav = sound.wav();
            Double stored = Double.isFinite(sound.peakDb()) ? sound.peakDb() : null;
            // 기기가 알려 준 길이는 실제와 다를 수 있어 파일로 다시 본다.
            if (sound.length().compareTo(longest.plus(LENGTH_SLACK)) > 0) {
                queue.finish(claimed.recordingId(), token, "too_long", stored, clock.instant());
                return true;
            }
            if (sound.peakDb() < settings.minPeakDb()) {
                queue.finish(claimed.recordingId(), token, "silent", stored, clock.instant());
                return true;
            }
            queue.markTranscribing(claimed.recordingId(), token, today, clock.instant());
            String text = audio.transcribe(wav);
            if (text == null || text.isBlank()) {
                queue.finish(claimed.recordingId(), token, "empty", stored, clock.instant());
                return true;
            }
            queue.fill(claimed.recordingId(), token, claimed.objectKey(), text.strip(), stored, clock.instant());
            return true;
        } catch (RuntimeException | IOException failure) {
            boolean retry = claimed.attempt() < settings.maxAttempts();
            LOGGER.warning("reading retranscribe failed: recording=" + claimed.recordingId() + " attempt="
                    + claimed.attempt() + " retry=" + retry + " cause=" + failure.getClass().getSimpleName()
                    + " root=" + root(failure));
            queue.fail(claimed.recordingId(), token, failure.getClass().getSimpleName(), retry, clock.instant());
            // 바깥 서비스가 죽었으면 쌓인 것을 한꺼번에 실패시키지 않게 이번 주기는 여기서 멈춘다.
            return false;
        } finally {
            deleteQuietly(temp);
            deleteQuietly(wav);
        }
    }

    private static void deleteQuietly(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // 임시 파일은 다음 기동의 정리에 맡긴다.
        }
    }

    /** 감싼 예외 안쪽의 진짜 원인. 다음에 실패 이유를 로그로 바로 볼 수 있게 종류와 앞 120자만 남긴다. */
    static String root(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage() == null ? "" : cause.getMessage().replaceAll("\\s+", " ");
        return cause.getClass().getSimpleName() + (message.isEmpty() ? "" : ": "
                + (message.length() > 120 ? message.substring(0, 120) : message));
    }
}
