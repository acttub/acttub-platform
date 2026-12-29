package com.acttub.actingapi.integration.media;

import org.opencv.core.Core;

/** 얼굴 찾기와 흐리기 중 먼저 쓰는 쪽이 한 번만 초기화한다. */
final class OpenCvRuntime {
    private static boolean loaded;

    private OpenCvRuntime() {
    }

    static synchronized void load() {
        if (loaded) return;
        nu.pattern.OpenCV.loadLocally();
        // 영상 하나가 컨테이너의 다른 일을 밀어내지 않도록 한 스레드만 쓴다.
        Core.setNumThreads(1);
        loaded = true;
    }
}
