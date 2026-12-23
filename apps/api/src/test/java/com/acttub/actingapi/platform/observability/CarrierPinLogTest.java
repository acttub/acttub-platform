package com.acttub.actingapi.platform.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jdk.jfr.consumer.RecordingFile;
import jdk.jfr.consumer.RecordingStream;
import jdk.management.VirtualThreadSchedulerMXBean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class CarrierPinLogTest {
    private final Logger logger = (Logger) LoggerFactory.getLogger(CarrierPinLog.class);
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();
    private RecordingStream stream;

    @BeforeEach
    void start() {
        events.start();
        logger.addAppender(events);
        stream = CarrierPinLog.start(Duration.ofSeconds(3));
    }

    /** 첫 묶임은 바로 적히고 그 뒤 3초의 묶임이 한 번에 적힌다. 모아 적는지 보려면 창을 먼저 연다. */
    private void openWindow() throws InterruptedException {
        pinCarrierInClassInit("com.acttub.First", 5);
        await().atMost(Duration.ofSeconds(20)).until(() -> lines("carrier pinned").stream()
                .anyMatch(line -> line.get("at").equals("com.acttub.First.<clinit>:-1")));
        events.list.clear();
    }

    @AfterEach
    void stop() {
        stream.close();
        logger.detachAppender(events);
    }

    @Test
    void startingWritesTheCarrierCount() {
        assertThat(lines("virtual thread scheduler")).singleElement().satisfies(line -> assertThat(line).containsEntry(
                "parallelism", ManagementFactory.getPlatformMXBean(VirtualThreadSchedulerMXBean.class).getParallelism()));
    }

    @Test
    void pinsAtOnePlaceBecomeOneLineThatNamesTheCode() throws Exception {
        openWindow();
        for (int i = 0; i < 3; i++) pinCarrierInClassInit("com.acttub.Nap", 40);

        await().atMost(Duration.ofSeconds(20)).until(() -> !lines("carrier pinned").isEmpty());

        assertThat(lines("carrier pinned")).singleElement().satisfies(line -> assertThat(line)
                .containsEntry("at", "com.acttub.Nap.<clinit>:-1")
                .containsEntry("count", 3)
                .hasEntrySatisfying("max_ms", ms -> assertThat((Long) ms).isBetween(30L, 3_000L))
                .hasEntrySatisfying("reason", reason -> assertThat((String) reason).contains("com.acttub.Nap.<clinit>"))
                .hasEntrySatisfying("stack", stack -> assertThat((String) stack)
                        .contains("java.lang.Thread.sleep").contains("com.acttub.Nap.<clinit>")));
        assertThat(lines("carrier pins skipped")).isEmpty();
    }

    @Test
    void placesOverTheLimitAreOnlyCounted() throws Exception {
        openWindow();
        for (int i = 0; i < CarrierPinLog.MAX_PLACES + 5; i++) pinCarrierInClassInit("com.acttub.Nap" + i, 5);

        await().atMost(Duration.ofSeconds(20)).until(() -> !lines("carrier pins skipped").isEmpty());

        assertThat(lines("carrier pinned")).hasSize(CarrierPinLog.MAX_PLACES);
        assertThat(lines("carrier pins skipped")).singleElement()
                .satisfies(line -> assertThat(line).containsEntry("count", 5));
    }

    /** 기본 설정의 JFR 기록에는 환경 변수 값이 들어 있다. 디스크에 잠깐 쓰는 기록에도 묶임 말고는 없어야 한다. */
    @Test
    void recordingOnDiskHoldsNothingButPins(@TempDir Path dir) throws Exception {
        pinCarrierInClassInit("com.acttub.Nap", 40);

        stream.dump(dir.resolve("pins.jfr"));

        assertThat(RecordingFile.readAllEvents(dir.resolve("pins.jfr")))
                .isNotEmpty()
                .allSatisfy(event -> assertThat(event.getEventType().getName()).isEqualTo("jdk.VirtualThreadPinned"));
    }

    private List<Map<String, Object>> lines(String message) {
        return List.copyOf(events.list).stream().filter(event -> event.getMessage().equals(message))
                .map(event -> event.getKeyValuePairs().stream().collect(Collectors.toMap(p -> p.key, p -> p.value)))
                .toList();
    }

    private static void pinCarrierInClassInit(String className, long millis) throws InterruptedException {
        byte[] body = ClassFile.of().build(ClassDesc.of(className), type -> type.withMethodBody(
                "<clinit>", MethodTypeDesc.ofDescriptor("()V"), ClassFile.ACC_STATIC, code -> code
                        .loadConstant(millis)
                        .invokestatic(ClassDesc.of("java.lang.Thread"), "sleep", MethodTypeDesc.ofDescriptor("(J)V"))
                        .return_()));
        var loader = new ClassLoader() {
            Class<?> define() {
                return defineClass(className, body, 0, body.length);
            }
        };
        Thread.ofVirtual().start(() -> {
            try {
                Class.forName(className, true, loader.define().getClassLoader());
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException(e);
            }
        }).join();
    }
}
