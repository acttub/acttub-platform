package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.acttub.actingapi.coaching.coach.CoachReadingAudio;
import com.acttub.actingapi.coaching.practice.PracticesFromReading;
import com.acttub.actingapi.integration.media.AudioJoiner;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.integration.storage.StoredObjectMetadata;
import com.acttub.actingapi.reading.reading.ReadingVoiceMaterial.Line;
import com.acttub.actingapi.reading.reading.ReadingVoiceMaterial.Recording;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** 코치가 올릴 재료를 준비하는 순서(reading.voice-coaching) — 무엇을 몇 번 내려받고, 누가 누구를 기다리는지. */
@Timeout(20)
class ReadingVoiceCoachingTest {
    private static final UUID USER = UUID.randomUUID();
    private static final UUID CHARACTER = UUID.randomUUID();

    private final List<String> downloaded = Collections.synchronizedList(new ArrayList<>());
    private final List<Path> locals = Collections.synchronizedList(new ArrayList<>());
    private volatile String missing;

    /** 연습 회차 id 를 리딩 회차 id 로도 쓴다. 회차마다 녹음이 세 개 있다. */
    private ReadingVoiceCoaching coaching(RecordingSounds sounds) {
        ReadingVoiceMaterials materials = mock(ReadingVoiceMaterials.class);
        when(materials.material(any(), any())).thenAnswer(call -> {
            UUID session = call.getArgument(1);
            List<Line> lines = new ArrayList<>();
            List<Recording> recordings = new ArrayList<>();
            for (int n = 1; n <= 3; n++) {
                UUID line = new UUID(session.getMostSignificantBits(), n);
                lines.add(new Line(line, n, "dialogue", "대사 " + n, CHARACTER, "니나"));
                recordings.add(new Recording(line, session + "/" + n, "audio/mp4", 2_000, 10, "대사 " + n, "stt"));
            }
            return new ReadingVoiceMaterials.Material(Set.of(CHARACTER), lines, recordings);
        });
        PracticesFromReading practices = new PracticesFromReading() {
            @Override
            public UUID practiceOf(UUID userId, UUID readingSessionId) {
                return readingSessionId;
            }

            @Override
            public UUID readingSessionOf(UUID userId, UUID practiceId) {
                return practiceId;
            }
        };
        ObjectStorage storage = storage();
        return new ReadingVoiceCoaching(materials, practices, () -> storage, sounds, new AudioJoiner());
    }

    @Test
    @DisplayName("reading.voice-coaching: 한 사람의 소리를 재는 동안 다른 사람의 준비는 기다리지 않는다")
    void othersDoNotWait() throws Exception {
        UUID slow = UUID.randomUUID();
        CountDownLatch measuring = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ReadingVoiceCoaching coaching = coaching(files -> {
            if (files.keySet().iterator().next().objectKey().startsWith(slow.toString())) {
                measuring.countDown();
                awaitQuietly(release);
            }
            return Map.of();
        });

        CompletableFuture<CoachReadingAudio.Prepared> first = CompletableFuture.supplyAsync(() -> coaching.prepare(USER, slow, false));
        assertThat(measuring.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            assertThat(CompletableFuture.supplyAsync(() -> coaching.prepare(USER, UUID.randomUUID(), false)).get(5, TimeUnit.SECONDS).material())
                    .contains("대사 1");
            assertThat(first).isNotDone();
        } finally {
            release.countDown();
        }
        assertThat(first.get(5, TimeUnit.SECONDS).material()).contains("대사 1");
    }

    @Test
    @DisplayName("reading.voice-coaching: 같은 녹음을 겹쳐 물어도 한 번만 내려받아 재고, 다음 물음은 내려받지 않는다")
    void sameRecordingsAreMeasuredOnce() throws Exception {
        AtomicInteger measured = new AtomicInteger();
        CountDownLatch measuring = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ReadingVoiceCoaching coaching = coaching(files -> {
            measured.incrementAndGet();
            assertThat(files.values()).hasSize(3).allSatisfy(file -> assertThat(file).exists());
            measuring.countDown();
            awaitQuietly(release);
            return Map.of();
        });
        UUID practice = UUID.randomUUID();

        CompletableFuture<CoachReadingAudio.Prepared> first = CompletableFuture.supplyAsync(() -> coaching.prepare(USER, practice, false));
        assertThat(measuring.await(5, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<CoachReadingAudio.Prepared> second = CompletableFuture.supplyAsync(() -> coaching.prepare(USER, practice, false));
        release.countDown();

        assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo(first.get(5, TimeUnit.SECONDS));
        coaching.prepare(USER, practice, false);
        assertThat(measured).hasValue(1);
        assertThat(downloaded).hasSize(3);
        assertThat(locals).allSatisfy(file -> assertThat(file.getParent()).doesNotExist());
    }

    @Test
    @DisplayName("reading.voice-coaching: 못 받은 녹음은 소리 재기에서 빠지고, 이은 소리가 필요하면 실패한다")
    void missingRecording() {
        List<Integer> measured = new ArrayList<>();
        ReadingVoiceCoaching coaching = coaching(files -> {
            files.keySet().forEach(clip -> measured.add(clip.number()));
            return Map.of();
        });
        UUID practice = UUID.randomUUID();
        missing = practice + "/2";

        assertThat(coaching.prepare(USER, practice, false).material()).contains("대사 2");
        assertThat(measured).containsExactly(1, 3);
        assertThatThrownBy(() -> coaching.prepare(USER, practice, true)).isInstanceOf(UncheckedIOException.class);
        assertThat(locals).allSatisfy(file -> assertThat(file.getParent()).doesNotExist());
    }

    @Test
    @DisplayName("reading.voice-coaching: 재다가 깨지면 그 자리를 비워 다음 물음이 다시 잰다")
    void brokenMeasuringIsRetried() {
        AtomicInteger tries = new AtomicInteger();
        ReadingVoiceCoaching coaching = coaching(files -> {
            if (tries.incrementAndGet() == 1) throw new IllegalStateException("broken");
            return Map.of();
        });
        UUID practice = UUID.randomUUID();

        assertThatThrownBy(() -> coaching.prepare(USER, practice, false)).hasMessage("broken");
        assertThat(coaching.prepare(USER, practice, false).material()).contains("대사 1");
        assertThat(tries).hasValue(2);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    private ObjectStorage storage() {
        return new ObjectStorage() {
            @Override
            public String presignUpload(String objectKey, String mimeType, long sizeBytes, int expiresInSeconds) {
                throw new UnsupportedOperationException();
            }

            @Override
            public String presignPlayback(String objectKey, int expiresInSeconds) {
                throw new UnsupportedOperationException();
            }

            @Override
            public StoredObjectMetadata head(String objectKey) {
                throw new UnsupportedOperationException();
            }

            @Override
            public StoredObjectMetadata downloadToPath(String objectKey, Path destination) {
                locals.add(destination);
                try {
                    if (objectKey.equals(missing)) throw new IOException("missing");
                    Files.writeString(destination, objectKey);
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
                downloaded.add(objectKey);
                return null;
            }

            @Override
            public void upload(String objectKey, String mimeType, Path source) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void delete(String objectKey) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
