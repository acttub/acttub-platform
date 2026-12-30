package com.acttub.actingapi.community.challenge.adapter.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import com.acttub.actingapi.integration.media.Ffmpeg;
import com.acttub.actingapi.integration.media.VideoProbe;
import com.acttub.actingapi.library.video.app.VideoStorage;
import com.acttub.actingapi.platform.web.ApiException;
import org.junit.jupiter.api.Test;

/** challenge.entry: 참여작의 길이는 저장된 객체를 읽어 잰 값이고, 읽을 수 없는 객체는 422 video_not_ready 다. */
class StorageEntryMediaTest {
    private static final String FRAME = "codec_type=video\nwidth=720\nheight=1280\n";
    private final List<List<String>> commands = new ArrayList<>();

    private StorageEntryMedia media(int exit, String output) {
        VideoStorage storage = new VideoStorage() {
            @Override public void requireConfigured() { }
            @Override public String presignUpload(String key, String type, long size, int seconds) { return null; }
            @Override public String presignPlayback(String key, int seconds) { return "https://storage.test/" + key; }
            @Override public Uploaded open(String key) { return null; }
            @Override public Stored copy(String source, Uploaded seen, String target) { return null; }
            @Override public boolean configured() { return true; }
            @Override public void download(String key, java.nio.file.Path destination) { }
            @Override public void upload(String key, String type, java.nio.file.Path source) { }
        };
        return new StorageEntryMedia(storage, new VideoProbe((command, timeout) -> {
            commands.add(command);
            if (exit != 0) throw new Ffmpeg.ExitFailure(exit);
            return output;
        }));
    }

    @Test void challengeEntry_measuresTheStoredObjectToTheNearestMillisecond() {
        assertThat(media(0, FRAME + "duration=60.0204\n").durationMs("videos/a")).isEqualTo(60_020);
        assertThat(commands.getFirst()).containsSubsequence("-f", "mov", "-protocol_whitelist", "https,tls,tcp", "-i", "https://storage.test/videos/a");
        assertThat(media(0, FRAME + "duration=45.000000").durationMs("videos/b")).isEqualTo(45_000);
    }

    @Test void challengeEntry_aFrameTooLargeToDecodeIsNotReady() {
        assertThatThrownBy(() -> media(0, "codec_type=video\nwidth=7680\nheight=4320\nduration=10.0\n").durationMs("videos/a"))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getMessage()).contains("video_not_ready"));
    }

    @Test void challengeEntry_unreadableOrMissingObjectsAreNotReady() {
        assertThatThrownBy(() -> media(1, "videos/a: Server returned 404 Not Found").durationMs("videos/a"))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getMessage()).contains("video_not_ready"));
        assertThatThrownBy(() -> media(0, FRAME + "duration=N/A").durationMs("videos/a"))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getMessage()).contains("video_not_ready"));
    }
}
