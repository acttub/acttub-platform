package com.acttub.actingapi.platform.observability;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;

import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordingStream;
import jdk.management.VirtualThreadSchedulerMXBean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 가상 스레드가 캐리어(가상 스레드를 돌리는 OS 스레드)를 묶은 채 기다린 자리를 로그로 남긴다(필드와 보는 법은
 * docs/deploy/DEPLOY-HOME.md 「로그」). 클래스를 불러오거나 초기화하다가 기다리면 캐리어를 내놓지 못하고, 캐리어가 모두 그렇게
 * 묶이면 서버 전체가 멈춘다(2026-12-14 dev).
 *
 * <p>기본 설정의 JFR 기록은 환경 변수(비밀값)까지 담으므로 쓰지 않는다. JFR 은 묶임이 풀린 뒤에 알리므로 끝내 풀리지 않은 묶임은
 * 남지 않는다.
 */
public final class CarrierPinLog {
    static final int MAX_PLACES = 20;
    private static final int STACK_LINES = 20;
    private static final long MAX_BYTES_ON_DISK = 16L << 20;
    private static final String EVENT = "jdk.VirtualThreadPinned";
    private static final Logger LOG = LoggerFactory.getLogger(CarrierPinLog.class);

    private record Pins(int count, RecordedEvent longest) {
        Pins and(Pins next) {
            return new Pins(count + next.count,
                    next.longest.getDuration().compareTo(longest.getDuration()) > 0 ? next.longest : longest);
        }
    }

    private static final class FirstPin {
        static {
            LockSupport.parkNanos(1_000_000);
        }
    }

    private final long windowNanos;
    // 아래 셋은 JFR 스트림의 스레드 하나만 읽고 쓴다.
    private final Map<String, Pins> pinsByPlace = new LinkedHashMap<>();
    private int skipped;
    private long nextWrite = System.nanoTime();

    private CarrierPinLog(Duration window) {
        this.windowNanos = window.toNanos();
    }

    /**
     * 캐리어 수를 한 줄 남기고, 묶인 자리를 많아야 10초에 한 번 모아 남긴다. 기록을 켜지 못해도 서버는 뜬다.
     *
     * <p>켜자마자 한 번 일부러 묶는다. 기록에 쓰는 클래스를 요청이 들어오기 전에 모두 불러 두지 않으면, 첫 묶임이 멈춤으로 이어질 때
     * 기록 스레드도 클래스를 불러오다 같은 jar 락에 걸려 한 줄도 남기지 못한다.
     */
    public static void start() {
        try {
            LOG.atInfo()
                    .addKeyValue("parallelism", ManagementFactory.getPlatformMXBean(VirtualThreadSchedulerMXBean.class)
                            .getParallelism())
                    .log("virtual thread scheduler");
            start(Duration.ofSeconds(10));
            Thread.ofVirtual().start(FirstPin::new);
        } catch (RuntimeException unavailable) {
            LOG.warn("carrier pin log unavailable", unavailable);
        }
    }

    static RecordingStream start(Duration window) {
        CarrierPinLog log = new CarrierPinLog(window);
        RecordingStream stream = new RecordingStream();
        stream.setReuse(false); // 창이 끝날 때까지 이벤트를 쥐고 있는다
        stream.setMaxSize(MAX_BYTES_ON_DISK); // 읽는 스레드가 막혀도 임시 파일이 끝없이 크지 않는다. 쓸 자리가 없으면 JFR 이 JVM 을 끝낸다
        stream.enable(EVENT).withoutThreshold().withStackTrace();
        stream.onEvent(EVENT, log::add);
        stream.onFlush(log::writeAtMostOncePerWindow); // JFR 이 1초마다 부른다
        stream.startAsync();
        return stream;
    }

    private void add(RecordedEvent pin) {
        String place = firstAppFrameOrTop(pin);
        if (pinsByPlace.size() == MAX_PLACES && !pinsByPlace.containsKey(place)) {
            skipped++;
        } else {
            pinsByPlace.merge(place, new Pins(1, pin), Pins::and);
        }
    }

    private void writeAtMostOncePerWindow() {
        if (pinsByPlace.isEmpty() || System.nanoTime() - nextWrite < 0) return;
        pinsByPlace.forEach((place, pins) -> LOG.atInfo()
                .addKeyValue("at", place)
                .addKeyValue("count", pins.count())
                .addKeyValue("max_ms", pins.longest().getDuration().toMillis())
                .addKeyValue("reason", pins.longest().getString("pinnedReason"))
                .addKeyValue("operation", pins.longest().getString("blockingOperation"))
                .addKeyValue("stack", frames(pins.longest()).stream().limit(STACK_LINES)
                        .map(CarrierPinLog::line).collect(Collectors.joining("\n")))
                .log("carrier pinned"));
        if (skipped > 0) LOG.atInfo().addKeyValue("count", skipped).log("carrier pins skipped");
        pinsByPlace.clear();
        skipped = 0;
        nextWrite = System.nanoTime() + windowNanos;
    }

    private static String firstAppFrameOrTop(RecordedEvent pin) {
        List<String> lines = frames(pin).stream().map(CarrierPinLog::line).toList();
        return lines.stream().filter(line -> line.startsWith("com.acttub.")).findFirst()
                .orElse(lines.isEmpty() ? "unknown" : lines.getFirst());
    }

    private static List<RecordedFrame> frames(RecordedEvent pin) {
        return pin.getStackTrace() == null ? List.of() : pin.getStackTrace().getFrames();
    }

    private static String line(RecordedFrame frame) {
        return frame.getMethod().getType().getName() + "." + frame.getMethod().getName() + ":" + frame.getLineNumber();
    }
}
