package com.acttub.actingapi.integration.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** 실제 OpenCV와 YuNet 모델을 읽어 빈 화면에 얼굴이 없다고 답하는지 본다. */
class YuNetFaceDetectorTest {

    @Test void loadsTheNativeAndFindsNoFaceInAPlainFrame() {
        byte[] gray = new byte[320 * 240 * 3];
        Arrays.fill(gray, (byte) 128);
        try (var detector = new YuNetFaceDetector()) {
            assertThat(detector.detect(gray, 320, 240)).isEmpty();
            // 크기가 바뀌어도 다시 쓴다.
            assertThat(detector.detect(new byte[160 * 120 * 3], 160, 120)).isEmpty();
        }
    }
}
