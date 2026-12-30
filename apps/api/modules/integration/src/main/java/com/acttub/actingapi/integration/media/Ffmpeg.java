package com.acttub.actingapi.integration.media;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import com.acttub.actingapi.integration.process.ChildProcess;

/**
 * ffmpeg·ffprobe 를 부르는 한 곳. 프로세스는 {@link ChildProcess} 로만 띄우고, 사용자가 올린 파일은 {@link #video}·{@link #audio}
 * 가 지은 입력 옵션으로만 연다.
 *
 * <p>{@link #produce} 는 {@link AudioExtractor}·{@link AudioTranscoder}·{@link PosterFrameExtractor} 가 파일 하나를 만드는 방식이다.
 * 입력 옆에 임시 파일을 만들고 {@link FfmpegLock} 을 잡고 돌린다. 빈 출력은 실패다. 실패하면 부분 출력을 지우고
 * 원래 예외를 그대로 던진다 — 무엇으로 감쌀지는 부르는 쪽이 정한다. ffmpeg 는 네트워크 의존이 아니라 External
 * Failure 로 분류하지 않는다.
 */
public final class Ffmpeg {
    /**
     * 받는 영상의 긴 변(px). 폰이 흔히 찍는 가장 큰 크기인 4K(3840x2160, 4096x2160)가 들어간다. 앱은 720px 로 줄여 올리고, 줄이지
     * 못했을 때만 원본이 온다. 작은 파일도 화면이 크면 푸는 데 메모리를 크게 쓰므로 풀기 전에 거절한다.
     */
    static final int MAX_SIDE = 4096;
    /** 받는 영상의 화소 수. 이만큼도 푸는 데 400~550MB 를 쓴다(컨테이너 2GB, 참조 프레임이 많은 h264·10비트 hevc 실측). */
    static final int MAX_PIXELS = 4096 * 2304;
    /**
     * 받는 소리의 표본율(Hz). 기기는 8,000~192,000 으로 녹음한다. 1Hz 로 적은 작은 파일은 16,000Hz 로 올리면서, 1억 Hz 로 적은 파일은
     * 내리는 필터를 지으면서 1~2GB 를 쓴다.
     */
    static final int MIN_SAMPLE_RATE = 4_000;
    static final int MAX_SAMPLE_RATE = 384_000;
    /** 소리의 표본율을 바꾸는 명령의 맨 앞에 두는 필터. 표본율이 너무 낮은 소리는 버리고 나머지는 그대로 지나간다. */
    static final String USABLE_SOUND = "aselect='gte(sample_rate," + MIN_SAMPLE_RATE + ")'";

    /**
     * 푸는 스레드가 늘면 프레임을 그만큼 더 들고 있어 하나로 푼다. 머리에 적은 크기와 실제 화면 크기가 다른 파일은
     * {@code -max_pixels} 가 푸는 자리에서 거절한다.
     */
    private static final List<String> DECODE_LIMITS =
            List.of("-threads", "1", "-max_pixels", String.valueOf(MAX_PIXELS));

    /** 메모리가 모자라 리눅스가 끈 프로세스의 종료 코드(128 + SIGKILL). 파일이 잘못된 것이 아니다. */
    private static final int KILLED = 137;

    private Ffmpeg() {
    }

    /** 프로세스가 스스로 0 이 아닌 코드로 끝났다. */
    public static final class ExitFailure extends IOException {
        public ExitFailure(int status) {
            super("ffmpeg exited with status " + status);
        }
    }

    /**
     * 영상을 여는 옵션({@code -i} 까지). 형식은 mp4·mov·3gp 를 함께 읽는 하나로 고정한다 — 내용을 보고 고르게 두면 다른 주소를
     * 가리키는 재생 목록도 열어 서버가 그 주소로 요청을 보낸다.
     *
     * @param input 파일 경로나 서명 주소
     */
    public static List<String> video(String input) {
        String protocols = input.startsWith("https:") ? "https,tls,tcp" : input.startsWith("http:") ? "http,tcp" : "file";
        return input(input, "-f", "mov", "-protocol_whitelist", protocols);
    }

    /**
     * 소리를 읽는 자리의 옵션({@code -i} 까지). 녹음은 기기마다 형식이 다르고 서버가 이은 WAV 도 들어와서 하나로 고정하지 않는다.
     * 다른 파일이나 주소를 가리키지 못하는 형식만 허용한다. 영상 파일의 소리도 이것으로 읽는다.
     */
    static List<String> audio(Path input) {
        return input(input.toString(), "-format_whitelist", "mov,matroska,webm,ogg,wav,w64,caf,mp3,aac,flac,amr,aiff",
                "-protocol_whitelist", "file");
    }

    private static List<String> input(String input, String... demuxer) {
        List<String> options = new ArrayList<>(DECODE_LIMITS);
        options.addAll(List.of(demuxer));
        options.addAll(List.of("-i", input));
        return List.copyOf(options);
    }

    /**
     * 소리를 16kHz 로 풀어 앞에서부터 {@code longest} 까지만 남기는 필터. 파일에 적힌 길이와 시각은 실제와 다를 수 있어({@code -t} 는 그
     * 시각을 믿는다) 풀어낸 소리의 양으로 자른다. 표본율이 너무 낮은 소리는 버린다({@link #USABLE_SOUND}).
     */
    static String resampled(Duration longest) {
        return USABLE_SOUND + ",aresample=16000,atrim=end_sample=" + longest.toMillis() * 16;
    }

    /** 앞·입력·뒤를 이어 한 명령으로 만든다. */
    static List<String> command(List<String> before, List<String> input, List<String> after) {
        List<String> command = new ArrayList<>(before);
        command.addAll(input);
        command.addAll(after);
        return List.copyOf(command);
    }

    @FunctionalInterface
    public interface CommandRunner {
        void run(List<String> command, Duration timeout) throws Exception;
    }

    /** 진짜 ffmpeg 프로세스. 시간이 넘으면 {@code ffmpeg <job> timed out} 으로 끝낸다. */
    static CommandRunner process(String job) {
        return process(job, ProcessBuilder.Redirect.DISCARD);
    }

    /** 표준 출력을 {@code output} 으로 받는다. */
    static CommandRunner process(String job, ProcessBuilder.Redirect output) {
        return (command, timeout) -> {
            Process process = ChildProcess.start(command, output);
            try {
                if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                    throw new IOException("ffmpeg " + job + " timed out");
                }
                if (process.exitValue() == KILLED) {
                    throw new IOException("ffmpeg " + job + " was killed");
                }
                if (process.exitValue() != 0) {
                    throw new ExitFailure(process.exitValue());
                }
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly();
                    process.waitFor();
                }
            }
        };
    }

    /**
     * {@code source} 옆에 {@code prefix*suffix} 파일을 만들어 그 경로로 명령을 짓고 돌린다. 반환한 파일은 호출자가
     * 지운다.
     *
     * @param wait 앞의 ffmpeg 일을 기다리는 한도
     */
    static Path produce(
            CommandRunner runner,
            Duration wait,
            Duration timeout,
            Path source,
            String prefix,
            String suffix,
            Function<Path, List<String>> command,
            String emptyMessage) throws Exception {
        Path output = null;
        try {
            output = Files.createTempFile(source.toAbsolutePath().getParent(), prefix, suffix);
            List<String> arguments = command.apply(output);
            FfmpegLock.run(wait, () -> {
                runner.run(arguments, timeout);
                return null;
            });
            if (Files.size(output) == 0) {
                throw new IOException(emptyMessage);
            }
            return output;
        } catch (Exception exception) {
            if (output != null) {
                try {
                    Files.deleteIfExists(output);
                } catch (IOException cleanup) {
                    exception.addSuppressed(cleanup);
                }
            }
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw exception;
        }
    }
}
