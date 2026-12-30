package com.acttub.actingapi.integration.media;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 올라온 영상을 ffprobe 로 잰다. 분석과 챌린지 참여가 풀기 전에 여기서 쓸 수 없는 영상을 거른다 — 기기가 적어 보낸 값은 쓰지
 * 않는다.
 */
public final class VideoProbe {
    static final Duration TIMEOUT = Duration.ofSeconds(30);

    /** ffprobe 실행 한 번. 표준 출력을 돌려준다. 0 이 아닌 종료 코드는 {@link Ffmpeg.ExitFailure} 다. */
    @FunctionalInterface
    public interface Runner {
        String run(List<String> command, Duration timeout) throws Exception;
    }

    /** 쓸 수 없는 영상 — 다른 형식, 깨진 파일, 영상 트랙이나 길이가 없음, 너무 큰 화면, 기기가 쓰지 않는 소리 표본율. 다시 재도 같다. */
    public static final class Unusable extends Exception {
        Unusable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final Runner runner;

    public VideoProbe() {
        this(VideoProbe::execute);
    }

    public VideoProbe(Runner runner) {
        this.runner = runner;
    }

    /**
     * 영상의 실제 길이(밀리초, 0 보다 크다).
     *
     * @param input 파일 경로나 서명 주소(머리만 읽는다)
     * @throws Unusable 쓸 수 없는 영상이다
     * @throws IllegalStateException 재지 못했다(시간 초과, ffprobe 없음)
     */
    public int durationMs(String input) throws Unusable {
        String measured;
        try {
            measured = probe(Ffmpeg.video(input), "-show_entries", "stream=codec_type,width,height,sample_rate:format=duration",
                    "-of", "default=noprint_wrappers=1");
        } catch (Ffmpeg.ExitFailure unreadable) {
            throw new Unusable("video is unreadable or its frame is too large", unreadable);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("video probe interrupted", interrupted);
        } catch (Exception failure) {
            throw new IllegalStateException("video probe failed", failure);
        }
        Map<String, String> found = new HashMap<>();
        String track = "";
        try {
            for (String line : measured.lines().toList()) {
                String[] entry = line.split("=", 2);
                // ffprobe 는 트랙마다 종류를 먼저 적는다. 화면은 첫 영상 트랙의 것이고(자막 트랙이 앞에, 표지 그림이 뒤에 있을 수 있다),
                // 표본율은 모든 소리 트랙의 것을 본다. 0 은 모른다는 뜻이다.
                if (entry[0].equals("codec_type")) {
                    track = entry[1];
                } else if (entry[0].equals("duration") || track.equals("video")) {
                    found.putIfAbsent(entry[0], entry[1]);
                }
                int rate = entry[0].equals("sample_rate") ? Integer.parseInt(entry[1]) : 0;
                if (rate != 0 && (rate < Ffmpeg.MIN_SAMPLE_RATE || rate > Ffmpeg.MAX_SAMPLE_RATE)) {
                    throw new Unusable("video has an unusable sample rate: " + rate, null);
                }
            }
            int width = Integer.parseInt(found.getOrDefault("width", ""));
            int height = Integer.parseInt(found.getOrDefault("height", ""));
            int durationMs = new BigDecimal(found.getOrDefault("duration", "")).multiply(BigDecimal.valueOf(1000))
                    .setScale(0, RoundingMode.HALF_EVEN).intValueExact();
            if (width <= 0 || height <= 0 || durationMs <= 0) {
                throw new Unusable("video has no frame or duration", null);
            }
            if (Math.max(width, height) > Ffmpeg.MAX_SIDE || (long) width * height > Ffmpeg.MAX_PIXELS) {
                throw new Unusable("video frame is too large: " + width + "x" + height, null);
            }
            return durationMs;
        } catch (ArithmeticException | NumberFormatException missing) {
            throw new Unusable("video has no frame or duration", missing);
        }
    }

    /**
     * 소리가 있는가. 첫 소리 트랙의 첫 표본 하나만 읽어 본다 — 트랙이 있다고 적혀 있어도 표본이 하나도 없으면 소리가 없는 것이다. 서버가 이은
     * 녹음(WAV)도 묻는다.
     */
    public boolean hasAudio(Path source) {
        try {
            return !probe(Ffmpeg.audio(source), "-select_streams", "a:0", "-read_intervals", "%+#1",
                    "-show_entries", "packet=stream_index", "-of", "csv=p=0").isBlank();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("audio track probe interrupted", failure);
        } catch (Exception failure) {
            throw new IllegalStateException("audio track probe failed", failure);
        }
    }

    private String probe(List<String> input, String... entries) throws Exception {
        return runner.run(Ffmpeg.command(List.of("ffprobe", "-v", "error"), input, List.of(entries)), TIMEOUT);
    }

    private static String execute(List<String> command, Duration timeout) throws Exception {
        Path output = Files.createTempFile("acttub-probe-", ".txt");
        try {
            Ffmpeg.process("probe", ProcessBuilder.Redirect.to(output.toFile())).run(command, timeout);
            return Files.readString(output);
        } finally {
            Files.deleteIfExists(output);
        }
    }
}
