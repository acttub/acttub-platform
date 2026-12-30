package com.acttub.actingapi.reading.reading.adapter.voice;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import java.util.logging.Logger;

import com.acttub.actingapi.coaching.coach.app.CoachReadingAudio;
import com.acttub.actingapi.coaching.practice.app.PracticesFromReading;
import com.acttub.actingapi.coaching.practice.app.ReadingVoice;
import com.acttub.actingapi.reading.reading.app.ReadingVoiceMaterials;
import com.acttub.actingapi.reading.reading.app.ReadingVoiceMaterials.Material;
import com.acttub.actingapi.reading.reading.app.RecordingSounds;
import com.acttub.actingapi.reading.reading.domain.ReadingVoiceMaterial;
import com.acttub.actingapi.reading.reading.domain.ReadingVoiceMaterial.Clip;
import com.acttub.actingapi.reading.reading.domain.RecordingRules;
import com.acttub.actingapi.reading.reading.domain.RecordingSoundCues;
import com.acttub.actingapi.integration.media.AudioJoiner;
import com.acttub.actingapi.integration.storage.ObjectStorage;

/**
 * 리딩 녹음 코칭(reading.voice-coaching, SOMA-791). 코칭 시작 전 확인(연습 도메인)과 코치가 올릴 소리·글(코치 도메인)을 준다.
 * 소리 든 내 대사 녹음만 대본 순서대로 골라({@link ReadingVoiceMaterial#prepare}) 내려받아 잇고, 서버가 잰 소리 단서를 붙인다.
 */
public class ReadingVoiceCoaching implements ReadingVoice, CoachReadingAudio {
    private static final Logger LOGGER = Logger.getLogger(ReadingVoiceCoaching.class.getName());

    private final ReadingVoiceMaterials materials;
    private final PracticesFromReading practices;
    private final Supplier<ObjectStorage> storage;
    private final RecordingSounds sounds;
    private final AudioJoiner joiner;
    /**
     * 회차·녹음별 모델 글. 오래된 것부터 버린다. 재는 동안에는 자리만 있어, 같은 녹음을 묻는 요청은 그 자리에서 기다리고 다른 사람의 요청은
     * 기다리지 않는다.
     */
    private final Map<String, CompletableFuture<String>> texts = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CompletableFuture<String>> eldest) {
            return size() > 200;
        }
    });

    public ReadingVoiceCoaching(ReadingVoiceMaterials materials, PracticesFromReading practices,
            Supplier<ObjectStorage> storage, RecordingSounds sounds, AudioJoiner joiner) {
        this.materials = materials;
        this.practices = practices;
        this.storage = storage;
        this.sounds = sounds == null ? RecordingSounds.NONE : sounds;
        this.joiner = joiner;
    }

    @Override
    public Check check(UUID userId, UUID readingSessionId) {
        Material material = materials.material(userId, readingSessionId);
        if (material == null) return Check.NOT_FOUND;
        return prepared(material).clips().size() >= ReadingVoiceMaterial.MIN_CLIPS ? Check.READY : Check.NOT_ENOUGH_AUDIO;
    }

    /** 리딩 완료 화면 카드: 열 수 있는지와 이미 시작한 코칭 회차. */
    public Availability availability(UUID userId, UUID readingSessionId) {
        Check check = check(userId, readingSessionId);
        if (check == Check.NOT_FOUND) return null;
        return new Availability(check == Check.READY, practices.practiceOf(userId, readingSessionId));
    }

    public record Availability(boolean available, UUID practiceId) {
    }

    @Override
    public CoachReadingAudio.Prepared prepare(UUID userId, UUID practiceId, boolean withAudio) {
        UUID readingSessionId = practices.readingSessionOf(userId, practiceId);
        if (readingSessionId == null) return null;
        Material material = materials.material(userId, readingSessionId);
        if (material == null) return null;
        ReadingVoiceMaterial.Prepared prepared = prepared(material);
        if (prepared.clips().isEmpty()) return null;
        Map<UUID, Integer> durations = new LinkedHashMap<>();
        for (ReadingVoiceMaterial.Recording recording : material.recordings()) {
            if (recording.lineId() != null) durations.put(recording.lineId(), recording.durationMs());
        }
        // 같은 녹음이면 같은 열쇠다 — 다시 녹음하면 객체 키가 바뀌어 새로 올린다.
        String sourceKey = readingSessionId + ":" + Integer.toHexString(String.join("|",
                prepared.clips().stream().map(Clip::objectKey).toList()).hashCode());
        // 소리 재기는 녹음을 내려받아 채점 서비스를 부른다 — 같은 녹음이면 턴마다 다시 재지 않고 처음 만든 글을 쓴다.
        String key = practiceId + ":" + sourceKey;
        CompletableFuture<String> mine = new CompletableFuture<>();
        CompletableFuture<String> other = texts.putIfAbsent(key, mine);
        if (other != null && !withAudio) return new CoachReadingAudio.Prepared(null, "audio/wav", sourceKey, await(other));
        try (Downloaded downloaded = new Downloaded(prepared.clips())) {
            if (other == null) {
                mine.complete(ReadingVoiceMaterial.modelText(prepared, durations,
                        RecordingSoundCues.block(RecordingSoundCues.pick(prepared.clips(), sounds.measure(downloaded.files)))));
            }
            String text = await(other == null ? mine : other);
            return new CoachReadingAudio.Prepared(withAudio ? join(downloaded) : null, "audio/wav", sourceKey, text);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        } finally {
            // 재다가 실패했으면 자리를 비워 다음 요청이 다시 잰다. 이미 끝났으면 아무 일도 하지 않는다.
            if (other == null && mine.completeExceptionally(new IllegalStateException("recording sounds were not measured"))) {
                texts.remove(key, mine);
            }
        }
    }

    private static String await(CompletableFuture<String> text) {
        try {
            return text.get();
        } catch (ExecutionException failure) {
            throw new IllegalStateException(failure.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static ReadingVoiceMaterial.Prepared prepared(Material material) {
        return ReadingVoiceMaterial.prepare(material.lines(), material.myCharacterIds(), material.recordings());
    }

    private Path join(Downloaded downloaded) throws IOException {
        if (downloaded.failure != null) throw downloaded.failure;
        Path joined = joiner.join(List.copyOf(downloaded.files.values()), ReadingVoiceMaterial.GAP_MS,
                Duration.ofMillis(RecordingRules.DURATION_MAX_MS));
        Path moved = Files.createTempFile("reading-voice-", ".wav", PosixFilePermissions.asFileAttribute(
                PosixFilePermissions.fromString("rw-------")));
        return Files.move(joined, moved, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * 임시 폴더에 내려받은 녹음. 재기와 잇기가 같은 파일을 쓴다. 배우의 목소리라 주인만 읽고 쓰게 만들고, 닫으면 폴더째 지운다. 못 받은
     * 녹음은 재기에서 빠지고 잇기에서는 실패다.
     */
    private final class Downloaded implements AutoCloseable {
        private final Path folder;
        private final Map<Clip, Path> files = new LinkedHashMap<>();
        private RuntimeException failure;

        Downloaded(List<Clip> clips) throws IOException {
            folder = Files.createTempDirectory("reading-voice-", PosixFilePermissions.asFileAttribute(
                    PosixFilePermissions.fromString("rwx------")));
            for (Clip clip : clips) {
                Path local = folder.resolve("clip-" + clip.number() + ".m4a");
                try {
                    storage.get().downloadToPath(clip.objectKey(), local);
                    files.put(clip, local);
                } catch (RuntimeException broken) {
                    LOGGER.warning("recording coach clip not downloaded: clip=" + clip.number() + " cause=" + broken);
                    failure = broken;
                }
            }
        }

        @Override
        public void close() {
            try (var rest = Files.list(folder)) {
                for (Path left : rest.toList()) Files.deleteIfExists(left);
                Files.deleteIfExists(folder);
            } catch (IOException ignored) {
                // 임시 폴더라 남아도 서버를 다시 띄우면 없어진다.
            }
        }
    }
}
