package com.acttub.actingapi.reading.reading.app;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 한꺼번에 도는 무거운 일의 자리. 서버 전체의 몫과 한 사람의 몫을 함께 본다 — 한 사람의 요청이 몰려도 다른 사람의 자리가 남는다. 일마다
 * 차지하는 무게를 부르는 쪽이 정한다. 서버 한 대 안에서만 센다.
 */
public final class AccountSlots {
    private record Use(int tasks, int weight) {}

    private static final Use NONE = new Use(0, 0);
    private final int server;
    private final int account;
    private final Map<UUID, Use> uses = new HashMap<>();
    private int total;

    /**
     * @param server 서버가 한꺼번에 받는 무게
     * @param account 한 사람이 한꺼번에 차지하는 무게
     */
    public AccountSlots(int server, int account) {
        this.server = server;
        this.account = account;
    }

    /**
     * 자리를 얻는다. 없으면 {@code wait} 까지 기다린다.
     *
     * @return 이 일까지 이 사람이 지금 하는 일의 수. 자리를 얻지 못했으면 0
     */
    public synchronized int enter(UUID userId, int weight, Duration wait) {
        long until = System.nanoTime() + wait.toNanos();
        while (true) {
            Use use = uses.getOrDefault(userId, NONE);
            if (total + weight <= server && use.weight + weight <= account) {
                total += weight;
                uses.put(userId, new Use(use.tasks + 1, use.weight + weight));
                return use.tasks + 1;
            }
            long left = until - System.nanoTime();
            if (left <= 0) return 0;
            try {
                TimeUnit.NANOSECONDS.timedWait(this, left);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                return 0;
            }
        }
    }

    /** {@link #enter} 로 얻은 자리를 같은 무게로 돌려준다. */
    public synchronized void leave(UUID userId, int weight) {
        total -= weight;
        uses.computeIfPresent(userId, (id, use) -> use.tasks == 1 ? null : new Use(use.tasks - 1, use.weight - weight));
        notifyAll();
    }
}
