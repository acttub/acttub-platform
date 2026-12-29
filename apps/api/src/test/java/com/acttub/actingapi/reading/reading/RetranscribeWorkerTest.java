package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.Retranscriptions.Claimed;
import org.junit.jupiter.api.Test;

/** 리딩 녹음 서버 다시 받아쓰기 일꾼: 무음은 보내지 않고, 소리가 있으면 받아써 채우고, 한도·실패면 멈춘다. */
class RetranscribeWorkerTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-30T09:00:00Z"), ZoneOffset.UTC);
    private static final UUID RECORDING = UUID.randomUUID();
    private static final RetranscribeSettings ON = new RetranscribeSettings(true, -36, 400, 60_000, 1_500, Duration.ofMinutes(5), 2);

    static final class FakeQueue {
        final Retranscriptions rows = mock(Retranscriptions.class);
        Claimed next;
        long transcribed;
        final List<String> events = new ArrayList<>();
        String filled;
        Double peak;

        FakeQueue() {
            when(rows.claimNext(any(), any(), anyInt(), any(), anyInt(), any())).thenAnswer(call -> {
                Claimed claimed = next;
                next = null;
                return claimed;
            });
            when(rows.transcribedOn(any())).thenAnswer(call -> transcribed);
            doAnswer(call -> events.add("enqueue")).when(rows).enqueue(any(), any(), any());
            doAnswer(call -> events.add("mark")).when(rows).markTranscribing(any(), any(), any(), any());
            when(rows.fill(any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
                events.add("fill");
                filled = call.getArgument(3);
                peak = call.getArgument(4);
                return true;
            });
            doAnswer(call -> {
                events.add(call.getArgument(2));
                peak = call.getArgument(3);
                return null;
            }).when(rows).finish(any(), any(), any(), any(), any());
            doAnswer(call -> {
                boolean retry = call.getArgument(3);
                return events.add((retry ? "retry:" : "failed:") + call.getArgument(2));
            }).when(rows).fail(any(), any(), any(), anyBoolean(), any());
            doAnswer(call -> events.add("release")).when(rows).release(any(), any(), any());
        }
    }

    static final class FakeAudio implements RetranscribeAudio {
        double peak = -12;
        Duration length = Duration.ofSeconds(4);
        Duration longest;
        Path wav;
        String text = "대사 하나";
        RuntimeException failure;
        int transcribed;

        @Override
        public Sound extract(Path recording, Duration longest) {
            this.longest = longest;
            try {
                wav = Files.createTempFile("retranscribe-test-", ".wav");
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
            return new Sound(wav, length, peak);
        }

        @Override
        public String transcribe(Path audio) {
            assertThat(audio).isEqualTo(wav).exists();
            transcribed += 1;
            if (failure != null) {
                throw failure;
            }
            return text;
        }
    }

    private final FakeQueue queue = new FakeQueue();
    private final FakeAudio audio = new FakeAudio();
    private final List<Path> downloaded = new ArrayList<>();
    private final PronunciationAudio storage = (key, destination) -> {
        downloaded.add(destination);
        try {
            Files.writeString(destination, "audio");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    };

    private RetranscribeWorker worker(RetranscribeSettings settings) {
        return new RetranscribeWorker(queue.rows, storage, audio, settings, CLOCK);
    }

    private static Claimed claimed(boolean current, Integer durationMs, int attempt) {
        return new Claimed(RECORDING, "rec/key", durationMs, attempt, current);
    }

    @Test
    void loudRecordingIsTranscribedAndFilled() {
        queue.next = claimed(true, 4_000, 1);
        assertThat(worker(ON).runOnce()).isTrue();
        assertThat(queue.events).containsExactly("mark", "fill");
        assertThat(queue.filled).isEqualTo("대사 하나");
        assertThat(queue.peak).isEqualTo(-12.0);
        assertThat(downloaded).hasSize(1);
        assertThat(downloaded.getFirst()).doesNotExist();
        assertThat(audio.wav).doesNotExist();
    }

    @Test
    void quietRecordingIsNotSentToTheModel() {
        queue.next = claimed(true, 4_000, 1);
        audio.peak = -45;
        assertThat(worker(ON).runOnce()).isTrue();
        assertThat(queue.events).containsExactly("silent");
        assertThat(audio.transcribed).isZero();
        assertThat(queue.peak).isEqualTo(-45.0);
    }

    @Test
    void digitalSilenceIsStoredWithoutAPeak() {
        queue.next = claimed(true, 4_000, 1);
        audio.peak = Double.NEGATIVE_INFINITY;
        assertThat(worker(ON).runOnce()).isTrue();
        assertThat(queue.events).containsExactly("silent");
        assertThat(queue.peak).isNull();
    }

    @Test
    void blankModelResultIsEmptyAndLeavesTheRecording() {
        queue.next = claimed(true, 4_000, 1);
        audio.text = "  ";
        assertThat(worker(ON).runOnce()).isTrue();
        assertThat(queue.events).containsExactly("mark", "empty");
    }

    @Test
    void replacedRecordingIsSkippedWithoutDownloading() {
        queue.next = claimed(false, 4_000, 1);
        assertThat(worker(ON).runOnce()).isTrue();
        assertThat(queue.events).containsExactly("stale");
        assertThat(downloaded).isEmpty();
    }

    @Test
    void longRecordingIsSkipped() {
        queue.next = claimed(true, 61_000, 1);
        assertThat(worker(ON).runOnce()).isTrue();
        assertThat(queue.events).containsExactly("too_long");
        assertThat(downloaded).isEmpty();
    }

    @Test
    void recordingLongerThanReportedIsNotSentToTheModel() {
        queue.next = claimed(true, 4_000, 1);
        audio.length = Duration.ofMillis(61_000);
        assertThat(worker(ON).runOnce()).isTrue();
        assertThat(audio.longest).as("파일이 아무리 길어도 이만큼만 뽑는다").isEqualTo(Duration.ofMillis(61_000));
        assertThat(queue.events).containsExactly("too_long");
        assertThat(audio.transcribed).isZero();
        assertThat(audio.wav).doesNotExist();

        audio.length = Duration.ofMillis(60_400);
        queue.next = claimed(true, 60_000, 1);
        assertThat(worker(ON).runOnce()).as("기기와 파일의 작은 차이는 봐준다").isTrue();
        assertThat(audio.transcribed).isOne();
    }

    @Test
    void shortRecordingIsSkippedBeforeTheDailyLimit() {
        queue.next = claimed(true, 1_499, 1);
        queue.transcribed = 400;
        assertThat(worker(ON).runOnce()).isTrue();
        assertThat(queue.events).containsExactly("too_short");
        assertThat(downloaded).isEmpty();
    }

    @Test
    void failureLogNamesTheRootCause() {
        var wrapped = new RuntimeException("audio transcription failed", new IllegalStateException("quota\n exceeded"));
        assertThat(RetranscribeWorker.root(wrapped)).isEqualTo("IllegalStateException: quota exceeded");
        assertThat(RetranscribeWorker.root(new IllegalStateException())).isEqualTo("IllegalStateException");
    }

    @Test
    void dailyLimitReleasesAndStops() {
        queue.next = claimed(true, 4_000, 1);
        queue.transcribed = 400;
        assertThat(worker(ON).runOnce()).isFalse();
        assertThat(queue.events).containsExactly("release");
        assertThat(downloaded).isEmpty();
    }

    @Test
    void failureRetriesOnceThenFailsAndStopsTheCycle() {
        audio.failure = new IllegalStateException("model down");
        queue.next = claimed(true, 4_000, 1);
        assertThat(worker(ON).runOnce()).isFalse();
        queue.next = claimed(true, 4_000, 2);
        assertThat(worker(ON).runOnce()).isFalse();
        assertThat(queue.events).containsExactly("mark", "retry:IllegalStateException", "mark", "failed:IllegalStateException");
    }

    @Test
    void disabledWorkerDoesNothing() {
        queue.next = claimed(true, 4_000, 1);
        assertThat(worker(new RetranscribeSettings(false, -36, 400, 60_000, 1_500, Duration.ofMinutes(5), 2)).runOnce()).isFalse();
        assertThat(queue.events).isEmpty();
    }
}
