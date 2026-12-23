package com.acttub.actingapi.integration.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlatformThreadFaceMosaicTest {
    @TempDir Path dir;

    @Test void rendersOneAtATimeOnAPlatformThreadWhileVirtualCallersWait() throws Exception {
        List<Boolean> virtual = new CopyOnWriteArrayList<>();
        List<Integer> together = new CopyOnWriteArrayList<>();
        AtomicInteger running = new AtomicInteger();
        FaceMosaic mosaic = new PlatformThreadFaceMosaic(renderer(source -> {
            virtual.add(Thread.currentThread().isVirtual());
            together.add(running.incrementAndGet());
            Thread.sleep(100);
            running.decrementAndGet();
            return source.resolveSibling("masked-" + source.getFileName());
        }));
        FutureTask<Path> first = new FutureTask<>(() -> mosaic.render(dir.resolve("a.mp4")));
        FutureTask<Path> second = new FutureTask<>(() -> mosaic.render(dir.resolve("b.mp4")));
        Thread.ofVirtual().start(first);
        Thread.ofVirtual().start(second);

        assertThat(first.get()).isEqualTo(dir.resolve("masked-a.mp4"));
        assertThat(second.get()).isEqualTo(dir.resolve("masked-b.mp4"));
        assertThat(virtual).containsExactly(false, false);
        assertThat(together).containsExactly(1, 1);
    }

    @Test void theRendererFailureReachesTheCallerUnchanged() {
        IOException broken = new IOException("ffmpeg face detection exited with status 1");
        assertThatThrownBy(() -> new PlatformThreadFaceMosaic(renderer(source -> { throw broken; })).render(dir)).isSameAs(broken);
        assertThatThrownBy(() -> new PlatformThreadFaceMosaic(renderer(source -> { throw new FaceMosaicRenderer.NoFaceFound(); })).render(dir))
                .isInstanceOf(FaceMosaicRenderer.NoFaceFound.class);
        assertThatThrownBy(() -> new PlatformThreadFaceMosaic(renderer(source -> { throw new UnsatisfiedLinkError("opencv"); })).render(dir))
                .isInstanceOf(UnsatisfiedLinkError.class);
    }

    @Test void anInterruptedCallerLeavesNoMaskedCopyAndItsQueuedTurnNeverStarts() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        List<Path> rendered = new CopyOnWriteArrayList<>();
        FaceMosaic mosaic = new PlatformThreadFaceMosaic(renderer(source -> {
            rendered.add(source);
            started.countDown();
            // 끊겨도 하던 단계는 마치고 사본을 낸다 — ffmpeg 파이프 읽기는 끊기지 않는다.
            while (finish.getCount() > 0) Thread.onSpinWait();
            Thread.interrupted();
            return Files.writeString(source.resolveSibling("masked-" + source.getFileName()), "masked");
        }));
        Interrupted running = new Interrupted(() -> mosaic.render(dir.resolve("running.mp4")));
        started.await();
        Interrupted queued = new Interrupted(() -> mosaic.render(dir.resolve("queued.mp4")));

        assertThat(queued.interrupt()).isInstanceOf(InterruptedException.class);
        assertThat(running.interrupt()).as("돌던 단계가 끝나기를 기다리지 않는다").isInstanceOf(InterruptedException.class);
        finish.countDown();
        Path next = mosaic.render(dir.resolve("next.mp4"));

        assertThat(next).as("앞의 두 일을 지나 다음 일이 돈다").exists();
        assertThat(dir.resolve("masked-running.mp4")).doesNotExist();
        assertThat(rendered).containsExactly(dir.resolve("running.mp4"), dir.resolve("next.mp4"));
    }

    private static final class Interrupted {
        private final List<Exception> thrown = new CopyOnWriteArrayList<>();
        private final Thread caller;

        Interrupted(java.util.concurrent.Callable<Path> render) {
            caller = Thread.ofVirtual().start(() -> {
                try {
                    render.call();
                } catch (Exception failure) {
                    thrown.add(failure);
                }
            });
            await().until(() -> caller.getState() == Thread.State.WAITING);
        }

        Exception interrupt() throws InterruptedException {
            caller.interrupt();
            assertThat(caller.join(java.time.Duration.ofSeconds(5))).isTrue();
            return thrown.getFirst();
        }
    }

    private interface Render {
        Path of(Path source) throws Exception;
    }

    private static FaceMosaic renderer(Render render) {
        return new FaceMosaic() {
            @Override public boolean available() { return true; }
            @Override public Path render(Path source) throws Exception { return render.of(source); }
        };
    }
}
