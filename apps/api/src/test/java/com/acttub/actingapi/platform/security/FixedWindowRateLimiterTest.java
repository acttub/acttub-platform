package com.acttub.actingapi.platform.security;
import static org.assertj.core.api.Assertions.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*; import org.junit.jupiter.api.Test;
class FixedWindowRateLimiterTest {@Test void concurrentRequestsAllowExactlySixty()throws Exception{FixedWindowRateLimiter limiter=new FixedWindowRateLimiter(()->1L);ExecutorService pool=Executors.newFixedThreadPool(20);try{var start=new CountDownLatch(1);var allowed=new AtomicInteger();var tasks=java.util.stream.IntStream.range(0,100).mapToObj(i->(Callable<Void>)()->{start.await();if(limiter.allow("same",60))allowed.incrementAndGet();return null;}).toList();var futures=tasks.stream().map(pool::submit).toList();start.countDown();for(var f:futures)f.get();assertThat(allowed).hasValue(60);}finally{pool.shutdownNow();}}
    @Test void spacesAreIndependentAndWindowResets(){AtomicLong now=new AtomicLong();FixedWindowRateLimiter limiter=new FixedWindowRateLimiter(now::get);assertThat(limiter.allow("user",1)).isTrue();assertThat(limiter.allow("auth-ip:127.0.0.1",1)).isTrue();assertThat(limiter.allow("user",1)).isFalse();now.set(60_000_000_000L);assertThat(limiter.allow("user",1)).isTrue();}
    @Test void aRequestHandledLateCountsInTheOpenWindow() {
        AtomicLong now = new AtomicLong(60_000_000_000L);
        FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(now::get);
        assertThat(limiter.allow("user", 1)).isTrue();
        now.set(59_999_999_999L);
        assertThat(limiter.allow("user", 1)).as("앞 창의 시각을 들고 늦게 온 요청").isFalse();
        now.set(60_000_000_001L);
        assertThat(limiter.allow("user", 1)).as("새 창의 수가 그대로 있다").isFalse();
    }
    @Test void aReservationTakenLateHoldsAndReturnsItsPlaceInTheOpenWindow() {
        AtomicLong now = new AtomicLong(60_000_000_000L);
        FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(now::get);
        assertThat(limiter.reserve("code", 2)).isNotNull();
        now.set(59_999_999_999L);
        FixedWindowRateLimiter.Reservation late = limiter.reserve("code", 2);
        assertThat(late).isNotNull();
        now.set(60_000_000_001L);
        assertThat(limiter.reserve("code", 2)).isNull();
        late.release();
        assertThat(limiter.reserve("code", 2)).isNotNull();
    }
    @Test void theClockMayOverflowInTheMiddleOfAWindow() {
        AtomicLong now = new AtomicLong(Long.MAX_VALUE);
        FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(now::get);
        assertThat(limiter.allow("user", 1)).isTrue();
        now.set(Long.MIN_VALUE);
        assertThat(limiter.allow("user", 1)).isFalse();
        now.addAndGet(60_000_000_000L);
        assertThat(limiter.allow("user", 1)).isTrue();
    }
    @Test void finishedWindowsAreForgottenButRunningOnesStay() {
        AtomicLong now = new AtomicLong();
        FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(now::get);
        for (int i = 0; i < 1000; i++) limiter.allow("ip:" + i, 1);
        assertThat(limiter.allow("guest", 1, java.time.Duration.ofHours(1))).isTrue();
        assertThat(limiter.tracked()).isEqualTo(1001);
        now.set(60_000_000_000L);
        assertThat(limiter.allow("next", 1)).isTrue();
        assertThat(limiter.tracked()).as("한 시간짜리 창과 방금 온 것만 남는다").isEqualTo(2);
        assertThat(limiter.allow("guest", 1, java.time.Duration.ofHours(1))).as("아직 안 끝난 창은 센 채로 있다").isFalse();
    }
}
