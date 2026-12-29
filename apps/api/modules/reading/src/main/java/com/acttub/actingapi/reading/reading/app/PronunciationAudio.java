package com.acttub.actingapi.reading.reading.app;

import java.nio.file.Path;

/** 채점할 녹음을 내려받는다. 녹음 업로드 포트({@link RecordingStorage})와 따로 두어 기존 포트를 넓히지 않는다. */
public interface PronunciationAudio {

    /** 녹음이 없으면 {@link Missing}, 그 밖의 실패는 저장소가 던진 그대로다. */
    void download(String objectKey, Path destination);

    /** 저장소에 그 녹음이 없다. 다시 받아도 같다. */
    final class Missing extends IllegalStateException {
        public Missing(String objectKey) {
            super("recording object is missing: " + objectKey);
        }
    }
}
