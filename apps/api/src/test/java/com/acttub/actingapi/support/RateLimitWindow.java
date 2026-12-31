package com.acttub.actingapi.support;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * 고정 창({@code FixedWindowRateLimiter})의 경계를 피해 한도를 세는 테스트를 돌린다.
 *
 * <p>운영 빈({@code RateLimiterConfiguration})의 창은 {@code System.nanoTime()} 이 창 길이의 배수를 넘을 때 바뀐다. 테스트가 같은 JVM
 * 에서 같은 시계를 읽으므로, 지금 창이 끝나기까지 남은 시간을 알 수 있다. 요청 묶음이 창 경계에 걸치면 카운터가 처음부터 세어
 * "61번째는 429" 같은 단언이 흔들린다.
 */
public final class RateLimitWindow {
    private RateLimitWindow() {
    }

    /** 1분 창에 {@code needed} 보다 적게 남았으면 다음 창이 열릴 때까지 기다린다. */
    public static void awaitRoom(Duration needed) throws InterruptedException {
        awaitRoom(needed, Duration.ofMinutes(1));
    }

    /** 길이가 {@code window} 인 창에 {@code needed} 보다 적게 남았으면 다음 창이 열릴 때까지 기다린다. */
    public static void awaitRoom(Duration needed, Duration window) throws InterruptedException {
        long left = window.toNanos() - Math.floorMod(System.nanoTime(), window.toNanos());
        if (left < needed.toNanos()) {
            TimeUnit.NANOSECONDS.sleep(left + TimeUnit.MILLISECONDS.toNanos(10));
        }
    }
}
