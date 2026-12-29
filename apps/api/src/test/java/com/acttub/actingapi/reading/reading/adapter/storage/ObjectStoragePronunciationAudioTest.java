package com.acttub.actingapi.reading.reading.adapter.storage;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.Optional;

import com.acttub.actingapi.platform.web.NoCredentialsError;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.integration.storage.StoredObjectMetadata;
import com.acttub.actingapi.reading.reading.app.PronunciationAudio;
import org.junit.jupiter.api.Test;

/** 채점할 녹음 받기: 스토리지가 있으면 그대로 받고, 없으면 설정 오류로 던진다(SOMA-606). */
class ObjectStoragePronunciationAudioTest {

    @Test
    void 스토리지에서_경로로_받는다() {
        ObjectStorage storage = mock(ObjectStorage.class);
        Path destination = Path.of("/tmp/pron-test.m4a");
        new ObjectStoragePronunciationAudio(Optional.of(storage)).download("rec/1", destination);
        verify(storage).downloadToPath("rec/1", destination);
    }

    @Test
    void 녹음이_없으면_없다고_하고_저장소가_답하지_못하면_그_실패를_던진다() {
        ObjectStorage storage = mock(ObjectStorage.class);
        IllegalStateException failure = new IllegalStateException("storage failed");
        when(storage.downloadToPath(any(), any())).thenThrow(failure);
        var audio = new ObjectStoragePronunciationAudio(Optional.of(storage));
        Path destination = Path.of("/tmp/x.m4a");

        assertThatThrownBy(() -> audio.download("rec/1", destination)).isInstanceOf(PronunciationAudio.Missing.class);

        when(storage.head("rec/1")).thenReturn(new StoredObjectMetadata(1L, "audio/mp4", "etag"));
        assertThatThrownBy(() -> audio.download("rec/1", destination)).isSameAs(failure);
    }

    @Test
    void 스토리지가_없으면_던진다() {
        var audio = new ObjectStoragePronunciationAudio(Optional.empty());
        assertThatThrownBy(() -> audio.download("rec/1", Path.of("/tmp/x.m4a"))).isInstanceOf(NoCredentialsError.class);
    }
}
