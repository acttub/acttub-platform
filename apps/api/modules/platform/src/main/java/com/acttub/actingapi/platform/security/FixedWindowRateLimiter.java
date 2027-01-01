package com.acttub.actingapi.platform.security;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * monotonic 시계 기반 분당 고정 윈도우. compute로 같은 key의 증감을 원자화한다.
 *
 * <p>창이 끝난 카운터는 1분에 한 번 지운다 — 키에 IP 와 계정이 들어가 두면 끝없이 쌓인다.
 *
 * <p>⚠ <b>카운터는 process-local 이고 창이 끝나기 전에는 지울 수단이 없다.</b> DB 를 {@code TRUNCATE} 해도
 * 남으므로, 한 컨텍스트 안에서 같은 키를 쓰는 테스트를 여럿 두면 앞의 것이 깎아 놓은 창에
 * 뒤의 것이 걸린다. 비우는 메서드를 다시 들이지 않는 것은 <b>운영 빈이 레이트리밋을 스스로
 * 풀 수 있게 되기 때문</b>이다 — 테스트는 키나 컨텍스트를 나눠서 푼다.
 */
public class FixedWindowRateLimiter {
    private record Counter(int count, long endsAt) {
        Counter plus(int more) {
            return new Counter(count + more, endsAt);
        }
    }

    private static final Duration MINUTE = Duration.ofMinutes(1);

    private final ConcurrentHashMap<String, Counter> counters = new ConcurrentHashMap<>();
    private final LongSupplier nanoClock;
    private final AtomicLong nextSweep;

    public FixedWindowRateLimiter(LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
        this.nextSweep = new AtomicLong(nanoClock.getAsLong() + MINUTE.toNanos());
    }

    public boolean allow(String key, int limit) {
        return allow(key, limit, MINUTE);
    }

    /**
     * 창의 길이를 고른다(게스트 만들기는 시간당으로 센다). 같은 키는 늘 같은 길이로 불러야 한다 —
     * 창의 끝이 길이에서 나온다.
     */
    public boolean allow(String key, int limit, Duration window) {
        long now = nanoClock.getAsLong();
        sweep(now);
        return counters.compute(key, (ignored, old) -> open(old, now, window).plus(1)).count() <= limit;
    }

    /**
     * {@code now} 에 셀 창. 저장된 창이 아직 끝나지 않았으면 그것이다 — 창이 바뀌는 순간 시각을 먼저 읽고 늦게 온 요청도 이미 열린
     * 새 창에 더하고, 그 수를 되돌리지 않는다. nanoTime 은 넘칠 수 있어 크기가 아니라 차이로 견준다.
     */
    private static Counter open(Counter stored, long now, Duration window) {
        if (stored != null && now - stored.endsAt() < 0) {
            return stored;
        }
        return new Counter(0, (Math.floorDiv(now, window.toNanos()) + 1) * window.toNanos());
    }

    /**
     * <b>틀린 시도만</b> 세는 자리에서 쓴다: 평가하기 전에 자리를 먼저 잡고, 틀리지 않았으면
     * {@link Reservation#release} 로 되돌려 준다. 한도를 읽고 평가한 뒤에 세면 겹쳐 온 요청이 모두 같은
     * 수를 보고 지나가므로, 확인과 증가를 한 {@code compute} 로 묶는다 — 평가 중인 시도도 자리를 차지한다.
     *
     * @return 이번 창의 자리가 다 찼으면 {@code null}
     */
    public Reservation reserve(String key, int limit) {
        long now = nanoClock.getAsLong();
        sweep(now);
        AtomicBoolean reserved = new AtomicBoolean();
        Counter counted = counters.compute(key, (ignored, old) -> {
            Counter current = open(old, now, MINUTE);
            reserved.set(current.count() < limit);
            return reserved.get() ? current.plus(1) : current;
        });
        return reserved.get() ? new Reservation(key, counted.endsAt()) : null;
    }

    /** 끝난 창을 지운다. 겹쳐 온 요청 가운데 하나만 훑는다. */
    private void sweep(long now) {
        long due = nextSweep.get();
        if (now - due >= 0 && nextSweep.compareAndSet(due, now + MINUTE.toNanos())) {
            counters.values().removeIf(counter -> now - counter.endsAt() >= 0);
        }
    }

    int tracked() {
        return counters.size();
    }

    /** {@link #reserve} 로 잡은 자리 하나. 되돌려 주지 않으면 그 창이 끝날 때까지 센 채로 남는다. */
    public final class Reservation {
        private final String key;
        /** 자리를 잡은 창의 끝. */
        private final long endsAt;
        private final AtomicBoolean released = new AtomicBoolean();

        private Reservation(String key, long endsAt) {
            this.key = key;
            this.endsAt = endsAt;
        }

        /** 창이 이미 넘어갔으면 아무것도 하지 않는다 — 새 창의 수는 이 자리를 센 적이 없다. */
        public void release() {
            if (!released.compareAndSet(false, true)) {
                return;
            }
            counters.computeIfPresent(key, (ignored, old) ->
                    old.endsAt() == endsAt && old.count() > 0 ? old.plus(-1) : old);
        }
    }
}
