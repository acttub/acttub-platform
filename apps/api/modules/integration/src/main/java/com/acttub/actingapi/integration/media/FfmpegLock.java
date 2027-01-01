package com.acttub.actingapi.integration.media;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/** ffmpeg 를 한 번에 하나만 돌리는 자물쇠. 먼저 온 것이 먼저 얻고, 시한 안에 못 얻으면 {@link Busy} 로 끝난다. */
public final class FfmpegLock {
    /** 요청 안에서 기다리는 한도. 앱이 코치 답을 기다리는 120초 안에 실패를 알려 다시 시도하게 한다. */
    static final Duration REQUEST_WAIT = Duration.ofSeconds(60);
    /** 뒤에서 도는 일이 기다리는 한도. 가장 오래 쥐는 일(얼굴 가리기)의 시한과 같다. */
    static final Duration BACKGROUND_WAIT = Duration.ofMinutes(10);

    private static final ReentrantLock LOCK = new ReentrantLock(true);

    /** 앞의 일이 끝나지 않아 시작하지 못했다. 파일 탓이 아니다. */
    public static final class Busy extends IOException {
        Busy() {
            super("ffmpeg is busy");
        }
    }

    private FfmpegLock() {
    }

    static <T> T run(Duration wait, Callable<T> operation) throws Exception {
        if (!LOCK.tryLock(wait.toNanos(), TimeUnit.NANOSECONDS)) {
            throw new Busy();
        }
        try {
            return operation.call();
        } finally {
            LOCK.unlock();
        }
    }
}
