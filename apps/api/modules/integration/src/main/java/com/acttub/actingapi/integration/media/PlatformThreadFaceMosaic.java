package com.acttub.actingapi.integration.media;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;

/**
 * 얼굴 가리기를 일반 스레드 하나에서 돌리고 부른 스레드는 결과만 기다린다. JVM 은 계산 중인 가상 스레드를 내리지 못해 얼굴 찾기와
 * 흐리기가 캐리어(CPU 1.5 인 서버에 둘)를 붙잡고, 그동안 다른 요청이 밀린다.
 *
 * <p>스레드는 하나면 된다. {@link FfmpegLock} 이 모든 가리기 단계를 서버에서 하나씩만 돌리므로 늘려도 빨라지지 않는다.
 *
 * <p>데몬 스레드이고 따로 닫지 않는다. 배포로 꺼질 때 HTTP 마무리(30초) 안의 답은 끝까지 가리고, 그래도 남은 것은 JVM 과 함께 사라져
 * compose {@code stop_grace_period}(40초)에 기다림을 더하지 않는다. 스프링 {@code ThreadPoolTaskExecutor} 의 기본값은 문맥이 닫히기
 * 시작할 때 새 일을 거절해, 마무리 중인 답이 가리기에서 실패한다.
 */
public final class PlatformThreadFaceMosaic implements FaceMosaic {
    private final FaceMosaic delegate;
    private final ExecutorService pool = Executors.newFixedThreadPool(1,
            Thread.ofPlatform().daemon(true).name("coach-face-mosaic-", 0).factory());

    public PlatformThreadFaceMosaic(FaceMosaic delegate) {
        this.delegate = delegate;
    }

    @Override
    public boolean available() {
        return delegate.available();
    }

    /** 기다리다 끊기면 차례가 오지 않은 가리기는 시작하지 않고, 돌던 것은 끊는다. 떠난 뒤에 나온 사본은 받을 곳이 없어 지운다. */
    @Override
    public Path render(Path source) throws Exception {
        FutureTask<Path> work = new FutureTask<>(() -> delegate.render(source)) {
            @Override
            protected void set(Path masked) {
                super.set(masked);
                if (isCancelled()) deleteQuietly(masked);
            }
        };
        pool.execute(work);
        try {
            return work.get();
        } catch (InterruptedException interrupted) {
            if (!work.cancel(true) && work.state() == Future.State.SUCCESS) deleteQuietly(work.resultNow());
            throw interrupted;
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof Error error) throw error;
            throw (Exception) failed.getCause();
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // 임시 폴더는 컨테이너 안에 있어 다음 배포 때 사라진다.
        }
    }
}
