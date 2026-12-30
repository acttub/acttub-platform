package com.acttub.actingapi.integration.media;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import com.acttub.actingapi.integration.process.ChildProcess;

/**
 * 영상을 그림 틀 안에 넣는다 (challenge.entry 공유 프레임). 빈 캔버스 위에 영상을 창 크기로 꽉 채워(가운데 잘라) 놓고, 창 자리가
 * 뚫린 틀 그림(PNG)을 덮는다. 원본 소리와 길이를 그대로 두고 H.264·AAC·yuv420p·faststart mp4 로 낸다.
 *
 * <p>영상 합성은 {@link Ffmpeg#produce} 로 {@link FfmpegLock} 을 잡고 돈다. 한 장면 뽑기({@link #still})는 저장소 주소에서
 * 앞부분만 읽는 짧은 일이라 락을 잡지 않는다 — 긴 합성 뒤에서 요청이 기다리지 않게.
 */
public final class FramedVideoComposer {
    /**
     * 참여 영상은 60초까지다(challenge.entry). 컨테이너 한도(CPU 1.5)에서 60초 영상이 720p 100초, 1080p60 125초, 줄이지 못하고 올린
     * 4K60 원본이 250~320초 걸렸다. 그동안 다른 ffmpeg 일이 모두 기다리므로 더 길게 두지 않는다.
     */
    static final Duration TIMEOUT = Duration.ofMinutes(5);
    private static final Duration STILL_TIMEOUT = Duration.ofSeconds(30);
    /** 한 장면은 이 시각에서 뜬다 — 첫 프레임은 검거나 흔들린 경우가 많다. 앱이 3초 미만 영상은 올리지 않는다. */
    static final String STILL_AT = "0.5";
    /** 한 장면은 메모리에 통째로 올리므로 이 상자보다 크면 비율대로 줄인다. 휴대폰 세로 영상(1080×1920)은 그대로다. */
    private static final String STILL_SCALE = "scale='min(1280,iw)':'min(2560,ih)':force_original_aspect_ratio=decrease";

    private final Ffmpeg.CommandRunner runner;
    private final VideoProbe probe;
    private final String ffmpeg;

    public FramedVideoComposer() {
        this(Ffmpeg.process("share frame"), new VideoProbe(), ChildProcess.find("ffmpeg"));
    }

    FramedVideoComposer(Ffmpeg.CommandRunner runner, VideoProbe probe, String ffmpeg) {
        this.runner = runner;
        this.probe = probe;
        this.ffmpeg = ffmpeg;
    }

    /** ffmpeg 가 PATH 에 있는가. */
    public boolean available() {
        return ffmpeg != null;
    }

    /**
     * {@code source} 옆에 틀을 씌운 mp4 를 만든다. 반환한 파일은 호출자가 지운다.
     *
     * @param overlay 캔버스 크기의 PNG. 창 자리는 투명하다
     * @param window  {x, y, 폭, 높이} — 캔버스 픽셀, 짝수
     */
    public Path compose(Path source, Path overlay, int width, int height, int[] window) throws Exception {
        if (ffmpeg == null) {
            throw new IllegalStateException("ffmpeg is unavailable");
        }
        boolean sound = probe.hasAudio(source);
        return Ffmpeg.produce(runner, FfmpegLock.BACKGROUND_WAIT, TIMEOUT, source, "acttub-frame-", ".mp4",
                output -> command(source, sound, overlay, width, height, window, output), "ffmpeg produced an empty framed video");
    }

    /** @param sound {@code source} 에 소리가 있는가 */
    List<String> command(Path source, boolean sound, Path overlay, int width, int height, int[] window, Path output) {
        // 아주 납작하거나 긴 영상은 짧은 변의 네 배만 가운데에서 남기고 키운다. 그대로 키우면 창을 채우느라 긴 변이 수십만 화소가 된다.
        // 창은 폭과 높이의 비가 4 안이라 잘린 곳은 어차피 창 밖이고, 비가 4 안인 영상은 이 자르기가 아무것도 바꾸지 않는다.
        // 틀 그림은 끝나지 않는 입력이다. 소리가 있으면 결과가 소리와 함께 끝나고(-shortest), 없으면 영상이 끝날 때 끝낸다. 소리가 영상보다 길면
        // 마지막 장면이 소리가 끝날 때까지 남으므로 소리가 있을 때는 영상에 맞춰 끝내지 않는다.
        String filter = "[0:v]crop='min(iw,4*ih)':'min(ih,4*iw)':exact=1,scale=" + window[2] + ":" + window[3] + ":force_original_aspect_ratio=increase,"
                + "crop=" + window[2] + ":" + window[3] + ",setsar=1[video];"
                + "[2:v][video]overlay=" + window[0] + ":" + window[1] + ":shortest=1[base];"
                + "[base][1:v]overlay=0:0" + (sound ? "" : ":shortest=1") + ",format=yuv420p[out]";
        List<String> after = new ArrayList<>(List.of(
                "-loop", "1", "-i", overlay.toString(),
                "-f", "lavfi", "-i", "color=c=black:s=" + width + "x" + height + ":r=30",
                "-filter_complex", filter,
                "-map", "[out]"));
        // 표본이 없는 소리 트랙을 옮기면 -shortest 가 맨 앞에서 끊어 빈 영상이 된다.
        if (sound) {
            after.addAll(List.of("-map", "0:a:0?"));
        }
        after.addAll(List.of("-map_metadata", "-1",
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-threads", "2", "-pix_fmt", "yuv420p", "-r", "30",
                "-c:a", "aac", "-b:a", "128k", "-shortest", "-movflags", "+faststart", output.toString()));
        return Ffmpeg.command(List.of(ffmpeg, "-v", "error", "-y"), Ffmpeg.video(source.toString()), after);
    }

    /** 영상({@code input} — 파일 경로나 서명 주소)의 한 장면을 PNG 바이트로 뽑는다. 회전은 반영되고, 아주 큰 영상은 줄여서 준다. */
    public byte[] still(String input) throws IOException, InterruptedException {
        if (ffmpeg == null) {
            throw new IllegalStateException("ffmpeg is unavailable");
        }
        // 파이프로 받으면 다 읽을 때까지 시한이 듣지 않아 파일로 받는다.
        Path png = Files.createTempFile("acttub-still-", ".png");
        try {
            runner.run(stillCommand(input, png), STILL_TIMEOUT);
            byte[] still = Files.readAllBytes(png);
            if (still.length == 0) {
                throw new IOException("ffmpeg produced an empty still");
            }
            return still;
        } catch (IOException | InterruptedException | RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IOException("ffmpeg still failed", failure);
        } finally {
            Files.deleteIfExists(png);
        }
    }

    List<String> stillCommand(String input, Path output) {
        List<String> before = new ArrayList<>(List.of(ffmpeg, "-v", "error", "-y"));
        if (input.startsWith("http")) {
            // 저장소가 멈춰도 끝나도록 읽기 시한(마이크로초)을 둔다.
            before.addAll(List.of("-rw_timeout", "15000000"));
        }
        before.addAll(List.of("-ss", STILL_AT));
        return Ffmpeg.command(before, Ffmpeg.video(input),
                List.of("-vf", STILL_SCALE, "-frames:v", "1", "-f", "image2", "-update", "1", "-vcodec", "png", output.toString()));
    }
}
