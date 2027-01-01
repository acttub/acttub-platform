package com.acttub.actingapi.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.integration.storage.StoredVideos;
import com.acttub.actingapi.support.FakeObjectStorage;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.Test;

class UploadMetadataCleanupTest {
    private final FakeObjectStorage storage = new FakeObjectStorage();
    private final RecordingFailureReporter failures = new RecordingFailureReporter();

    @Test
    void everyStoredPhotoIsCleanedAndRunningAgainChangesNothing() {
        storage.putPhoto("profile/a.jpg", "jpg");
        storage.putPhoto("portfolio/b.heic", "heic");
        storage.put("profile/broken.png", 3);
        storage.heads.put("profile/broken.png", new byte[] {1, 2, 3});
        var cleanup = new UploadMetadataCleanup(
                List.of(() -> List.of("profile/a.jpg", "profile/gone.jpg", "profile/broken.png"), () -> List.of("portfolio/b.heic")),
                List.of(), Optional.of(storage), failures);

        cleanup.run();
        byte[] first = storage.heads.get("profile/a.jpg");
        cleanup.run();

        assertThat(text("profile/a.jpg")).doesNotContain("FakeMake");
        assertThat(text("portfolio/b.heic")).doesNotContain("FakeMake");
        assertThat(storage.heads.get("profile/a.jpg")).as("고칠 것이 없으면 다시 쓰지 않는다").isSameAs(first);
        assertThat(storage.heads.get("profile/broken.png")).as("읽을 수 없는 사진은 그대로 둔다").containsExactly(1, 2, 3);
        assertThat(storage.objects).as("없는 객체를 만들지 않는다").doesNotContainKey("profile/gone.jpg");
        assertThat(failures.reports()).isEmpty();
    }

    @Test
    void aPhotoDeletedMeanwhileDoesNotComeBackAndAFailureDoesNotStopTheRest() {
        storage.putPhoto("profile/deleted.jpg", "jpg");
        storage.putPhoto("profile/next.jpg", "jpg");
        List<String> keys = new ArrayList<>(List.of("profile/deleted.jpg"));
        ObjectStorage failing = spy(storage);
        doThrow(new IllegalStateException("storage is down")).when(failing).head("portfolio/unreachable.jpg");
        var cleanup = new UploadMetadataCleanup(List.of(() -> {
            List<String> now = List.copyOf(keys);
            keys.clear();
            return now;
        }, () -> List.of("portfolio/unreachable.jpg", "profile/next.jpg")), List.of(), Optional.of(failing), failures);

        cleanup.run();

        assertThat(storage.objects).containsOnlyKeys("profile/next.jpg");
        assertThat(text("profile/next.jpg")).doesNotContain("FakeMake");
        assertThat(failures.contexts()).containsExactly("UploadMetadataCleanup.run");
    }

    @Test
    void everyStoredVideoIsCleanedAndItsExpectedChecksumFollows() {
        storage.putVideo("videos/a.mov");
        storage.put("videos/clean.mp4", 100);
        storage.put("videos/broken.mp4", 100);
        storage.heads.put("videos/broken.mp4", new byte[] {1, 2, 3});
        Map<String, List<String>> expected = new HashMap<>();
        var videos = new Videos(List.of("videos/a.mov", "videos/clean.mp4", "videos/broken.mp4", "videos/gone.mp4"), expected);
        String broken = storage.head("videos/broken.mp4").etag();
        String clean = storage.head("videos/clean.mp4").etag();
        var cleanup = new UploadMetadataCleanup(List.of(), List.of(videos), Optional.of(storage), failures);

        cleanup.run();
        String cleaned = storage.head("videos/a.mov").etag();
        assertThat(new String(storage.read("videos/a.mov", 0, 10_000), StandardCharsets.ISO_8859_1)).doesNotContain("37.5");
        assertThat(expected).as("다시 쓰는 동안은 견주지 않고, 끝나면 새 파일의 값을 견준다").isEqualTo(Map.of(
                "videos/a.mov", Arrays.asList(null, cleaned),
                "videos/clean.mp4", Arrays.asList(null, clean),
                "videos/broken.mp4", Arrays.asList(null, broken)));

        cleanup.run();
        assertThat(storage.head("videos/a.mov").etag()).as("고칠 것이 없으면 다시 쓰지 않는다").isEqualTo(cleaned);
        assertThat(storage.objects).doesNotContainKey("videos/gone.mp4");
        assertThat(failures.reports()).isEmpty();
    }

    private record Videos(List<String> videoKeys, Map<String, List<String>> expected) implements StoredVideos {
        @Override
        public void expect(String objectKey, String etag) {
            expected.computeIfAbsent(objectKey, key -> new ArrayList<>()).add(etag);
        }
    }

    private String text(String objectKey) {
        return new String(storage.heads.get(objectKey), StandardCharsets.ISO_8859_1);
    }
}
