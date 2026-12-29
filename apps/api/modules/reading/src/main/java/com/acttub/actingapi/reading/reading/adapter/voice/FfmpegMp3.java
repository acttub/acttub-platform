package com.acttub.actingapi.reading.reading.adapter.voice;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.acttub.actingapi.integration.process.ChildProcess;

/**
 * S3 Pro 단계가 준 mp3 를 24kHz·16bit·mono PCM 으로 푼다. ffmpeg 를 표준 입출력 파이프로 부르고 임시 파일을 쓰지 않는다. 입력 쓰기와
 * 출력 읽기는 다른 스레드다 — 한쪽이 파이프 버퍼를 채운 채 서로 기다리지 않게 한다.
 *
 * <p>{@code FfmpegLock} 은 잡지 않는다. 그 락은 몇 분짜리 영상 압축과 줄을 서므로 대사 하나가 그 뒤에 묶인다. 풀기는 짧고 동시에
 * 몇 개 돌아도 된다.
 */
public final class FfmpegMp3 {
    static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final List<String> COMMAND = List.of("ffmpeg", "-hide_banner", "-loglevel", "error",
            "-i", "pipe:0", "-f", "s16le", "-ac", "1", "-ar", "24000", "pipe:1");

    private FfmpegMp3() {}

    public static byte[] decode(byte[] mp3) {
        return decode(mp3, TIMEOUT);
    }

    static byte[] decode(byte[] mp3, Duration timeout) {
        return pipe(COMMAND, mp3, timeout);
    }

    /** {@code command} 에 {@code input} 을 표준 입력으로 넣고 표준 출력을 받는다. */
    private static byte[] pipe(List<String> command, byte[] input, Duration timeout) {
        long until = System.nanoTime() + timeout.toNanos();
        Process process;
        try {
            process = ChildProcess.start(command, ProcessBuilder.Redirect.PIPE);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        InputStream stdout = process.getInputStream();
        try {
            Thread.ofVirtual().start(() -> feed(process, input));
            FutureTask<byte[]> output = new FutureTask<>(stdout::readAllBytes);
            Thread.ofVirtual().start(output);
            byte[] pcm = output.get(until - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (!process.waitFor(until - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                throw new IllegalStateException("ffmpeg mp3 decode timed out");
            }
            if (process.exitValue() != 0) throw new IllegalStateException("ffmpeg exited with status " + process.exitValue());
            return pcm;
        } catch (TimeoutException error) {
            throw new IllegalStateException("ffmpeg mp3 decode timed out", error);
        } catch (ExecutionException error) {
            throw new IllegalStateException("ffmpeg output could not be read", error.getCause());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        } finally {
            // 먼저 끝내야 읽던 스레드가 풀려나고 출력 파이프를 닫을 수 있다.
            if (process.isAlive()) process.destroyForcibly();
            try {
                stdout.close();
            } catch (IOException ignored) {
                // 닫지 못한 파이프는 프로세스와 함께 정리된다.
            }
        }
    }

    private static void feed(Process process, byte[] mp3) {
        try (OutputStream stdin = process.getOutputStream()) {
            stdin.write(mp3);
        } catch (IOException ignored) {
            // ffmpeg 가 입력을 다 읽기 전에 끝났다 — 종료 코드가 까닭을 말한다.
        }
    }
}
