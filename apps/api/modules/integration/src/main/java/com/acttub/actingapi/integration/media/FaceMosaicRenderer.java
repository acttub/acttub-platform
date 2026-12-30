package com.acttub.actingapi.integration.media;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.acttub.actingapi.integration.process.ChildProcess;

/**
 * 참여작 영상의 얼굴을 타원 흐림으로 가린 사본을 만든다 (challenge.entry 얼굴 모자이크). 원본은 건드리지 않는다.
 *
 * <p>두 번 읽는다. <b>찾기</b>는 ffmpeg 가 30fps·작은 크기로 풀어 준 프레임에서 {@value #STRIDE} 프레임마다 얼굴을
 * 찾는다(긴 변 {@value #DETECT_LONG_SIDE}). <b>그리기</b>는 같은 30fps 로 다시 풀어 프레임마다 그 근처에서 찾은 얼굴을 모두 타원으로 흐리고 ffmpeg 로
 * 다시 압축하며 원본 소리를 붙인다. 근처란 앞으로 {@value #LEAD_FRAMES} 프레임·뒤로 {@value #HOLD_FRAMES}
 * 프레임(1초)이다 — 찾기 사이에 얼굴이 움직여도 직전 상자가 남는다. 타원은 이마부터 턱 바로 아래까지이고 목은
 * 남긴다({@link #blurFaces}).
 *
 * <p><b>놓친 동안에도 가린다.</b> 고개를 돌리거나 손에 가려 찾지 못한 구간은 앞뒤로 찾은 자리를 이어 조금 크게 가리고, 처음 찾기
 * 전과 마지막으로 찾은 뒤는 그 자리를 가린다({@link Missed}). 얼굴이 화면 밖이면 빈 곳이 흐려지지만, 가려 달라고 고른
 * 영상이라 드러나는 것보다 낫다.
 *
 * <p><b>얼굴을 한 번도 찾지 못하면 {@link NoFaceFound} 다</b> — 가리지 못한 사본은 만들지 않는다. 그다음은 부르는 쪽이
 * 정한다. 연습 분석과 코치는 원본으로 이어 가고(practice.start), 챌린지 참여작은 얼굴 가리기를 끄고 원본으로 둔다
 * (challenge.entry). 각 단계는 {@link FfmpegLock} 을 따로 잡는다 — 다른 영상 일이 그 사이에 끼어든다.
 */
public final class FaceMosaicRenderer implements FaceMosaic {
    static final int FPS = 30;
    static final int STRIDE = 3;
    static final int LEAD_FRAMES = STRIDE + 3;
    static final int HOLD_FRAMES = FPS;
    /** 타원 가로 반지름 = 찾은 얼굴 폭 × 이 값. 귀 앞까지 덮는다. */
    static final double OVAL_RX = 0.62;
    /** 타원 세로 반지름 = 찾은 얼굴 높이 × 이 값. */
    static final double OVAL_RY = 0.68;
    /** 타원 중심을 얼굴 높이의 이만큼 올린다 — 이마는 덮고 목은 남긴다. */
    static final double OVAL_LIFT = 0.1;
    /** 타원 바깥쪽 이 비율 구간에서 흐림이 원본으로 서서히 돌아간다. */
    static final double FEATHER = 0.14;
    /** 흐림 반경 = 찾은 얼굴 폭 / 이 값. */
    static final int BLUR_PER_FACE = 7;
    static final int MIN_RADIUS = 4;
    /** 놓친 지 1초가 되면 상자를 이만큼 키운다. 그 사이 얼굴이 어디로 움직였는지 모른다. */
    static final double GROW = 0.3;
    /** 이만큼(1초어치) 찾지 못한 얼굴은 잘못 본 무늬일 때가 많다. 다른 얼굴이 있으면 놓친 동안을 잇지 않는다. */
    static final int STEADY_SAMPLES = FPS / STRIDE;
    private static final int OUTPUT_LONG_SIDE = 1280;
    private static final int DETECT_LONG_SIDE = 960;
    /** 영상 하나에 쓰는 시간. 락을 기다린 시간은 세지 않는다. */
    private static final Duration TIMEOUT = Duration.ofMinutes(10);

    /** 진짜 ffmpeg 프로세스를 띄운다. 표준 오류는 버린다. */
    @FunctionalInterface
    public interface Launcher {
        Process start(List<String> command) throws IOException;
    }

    /** 영상 전체에서 얼굴을 하나도 찾지 못했다. 다시 해도 같다. */
    public static final class NoFaceFound extends Exception {
        public NoFaceFound() {
            super("no face found in the video");
        }
    }

    /** 시한 안에 끝내지 못했다. 같은 영상은 다시 해도 같다. */
    public static final class TimedOut extends IOException {
        public TimedOut(Throwable cause) {
            super("face mosaic timed out", cause);
        }
    }

    @FunctionalInterface
    private interface Step<T> {
        T run(long deadline) throws Exception;
    }

    private final Supplier<FaceDetector> detectors;
    private final Launcher launcher;
    private final String ffmpeg;
    private final Duration timeout;
    private final VideoProbe probe = new VideoProbe();

    public FaceMosaicRenderer() {
        this(YuNetFaceDetector::new);
    }

    /** PATH 의 ffmpeg 로 돌리되 얼굴 찾기만 바꿔 끼운다(시험에서 네이티브 없이 전체 흐름을 볼 때). */
    public FaceMosaicRenderer(Supplier<FaceDetector> detectors) {
        this(detectors, FaceMosaicRenderer::launch, ChildProcess.find("ffmpeg"), TIMEOUT);
    }

    FaceMosaicRenderer(Supplier<FaceDetector> detectors, Launcher launcher, String ffmpeg, Duration timeout) {
        this.detectors = detectors;
        this.launcher = launcher;
        this.ffmpeg = ffmpeg;
        this.timeout = timeout;
    }

    /** ffmpeg 가 PATH 에 있는가. 없으면 워커가 아무것도 집지 않는다. */
    @Override
    public boolean available() {
        return ffmpeg != null;
    }

    /**
     * {@code source} 옆에 모자이크한 mp4 를 만든다. 반환한 파일은 호출자가 지운다.
     *
     * @throws NoFaceFound 얼굴을 한 번도 찾지 못했다
     * @throws TimedOut 시한을 넘겼다
     */
    @Override
    public Path render(Path source) throws Exception {
        if (ffmpeg == null) {
            throw new IllegalStateException("ffmpeg is unavailable");
        }
        long[] left = {timeout.toNanos()};
        int[] display = step(left, deadline -> displaySize(source, deadline));
        int[] output = fit(display[0], display[1], OUTPUT_LONG_SIDE);
        int[] small = fit(display[0], display[1], DETECT_LONG_SIDE);
        Plan plan = step(left, deadline -> detect(source, small, deadline));
        if (plan.empty()) {
            throw new NoFaceFound();
        }
        boolean sound = probe.hasAudio(source);
        Path out = Files.createTempFile(source.toAbsolutePath().getParent(), "acttub-mosaic-", ".mp4");
        try {
            step(left, deadline -> {
                draw(source, sound, out, output, plan, deadline);
                return null;
            });
            if (Files.size(out) == 0) {
                throw new IOException("ffmpeg produced an empty mosaic");
            }
            return out;
        } catch (Exception failure) {
            Files.deleteIfExists(out);
            throw failure;
        }
    }

    /** 한 단계를 락을 잡고 돌린다. 남은 시간은 세 단계가 함께 쓰고, 락을 잡은 뒤부터 준다. */
    private static <T> T step(long[] left, Step<T> work) throws Exception {
        return FfmpegLock.run(FfmpegLock.BACKGROUND_WAIT, () -> {
            long started = System.nanoTime();
            long deadline = started + left[0];
            try {
                return work.run(deadline);
            } catch (IOException failure) {
                // 시한이 되면 지켜보던 스레드가 프로세스를 끝내 읽기나 종료 확인이 실패한다.
                if (System.nanoTime() - deadline >= 0) throw new TimedOut(failure);
                throw failure;
            } finally {
                left[0] -= System.nanoTime() - started;
            }
        });
    }

    /** 회전을 반영한 표시 크기. 프레임을 풀지 않고 영상 정보만 묻는다. */
    private int[] displaySize(Path source, long deadline) throws IOException, InterruptedException {
        Process process = launcher.start(Ffmpeg.command(List.of("ffprobe", "-v", "error"), Ffmpeg.video(source.toString()),
                List.of("-select_streams", "V:0", "-show_entries", "stream=width,height:stream_side_data=rotation",
                        "-of", "default=noprint_wrappers=1")));
        Watchdog watchdog = new Watchdog(deadline, process);
        try {
            String info = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            finish(process, "size probe");
            return displaySize(info);
        } finally {
            watchdog.stop();
            process.destroyForcibly();
        }
    }

    private Plan detect(Path source, int[] size, long deadline) throws IOException, InterruptedException {
        Process decoder = launcher.start(decode(source, size));
        Watchdog watchdog = new Watchdog(deadline, decoder);
        try (FaceDetector detector = detectors.get();
             InputStream in = new BufferedInputStream(decoder.getInputStream(), 1 << 20)) {
            byte[] frame = new byte[size[0] * size[1] * 3];
            Map<Integer, List<double[]>> samples = new HashMap<>();
            int index = 0;
            while (readFrame(in, frame)) {
                if (index % STRIDE == 0) {
                    List<double[]> found = new ArrayList<>();
                    for (FaceDetector.Box box : detector.detect(frame, size[0], size[1])) {
                        // 크기와 무관한 비율로 남긴다 — 그리기는 더 큰 프레임이다.
                        found.add(new double[] {box.x() / size[0], box.y() / size[1],
                            box.width() / size[0], box.height() / size[1]});
                    }
                    if (!found.isEmpty()) {
                        samples.put(index, found);
                    }
                }
                index++;
            }
            finish(decoder, "face detection");
            return new Plan(samples);
        } finally {
            watchdog.stop();
            decoder.destroyForcibly();
        }
    }

    private void draw(Path source, boolean sound, Path out, int[] size, Plan plan, long deadline) throws IOException, InterruptedException {
        int width = size[0];
        int height = size[1];
        Process decoder = launcher.start(decode(source, size));
        // 표본이 없는 소리 트랙을 옮기면 -shortest 가 맨 앞에서 끊어 빈 영상이 된다.
        List<String> encoding = new ArrayList<>(List.of("-map", "0:v:0"));
        if (sound) {
            encoding.addAll(List.of("-map", "1:a:0?"));
        }
        encoding.addAll(List.of(
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-threads", "1", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-b:a", "128k", "-shortest", "-movflags", "+faststart", out.toString()));
        Process encoder = launcher.start(Ffmpeg.command(List.of(ffmpeg, "-v", "error", "-y",
                "-f", "rawvideo", "-pix_fmt", "bgr24", "-s", width + "x" + height, "-framerate", String.valueOf(FPS),
                "-i", "-"), Ffmpeg.video(source.toString()), encoding));
        Watchdog watchdog = new Watchdog(deadline, decoder, encoder);
        try (InputStream in = new BufferedInputStream(decoder.getInputStream(), 1 << 20);
             OutputStream sink = new BufferedOutputStream(encoder.getOutputStream(), 1 << 20)) {
            byte[] frame = new byte[width * height * 3];
            int index = 0;
            while (readFrame(in, frame)) {
                blurFaces(frame, width, height, plan.boxes(index));
                sink.write(frame);
                index++;
            }
            sink.flush();
            sink.close();
            finish(decoder, "mosaic decode");
            finish(encoder, "mosaic encode");
        } finally {
            watchdog.stop();
            decoder.destroyForcibly();
            encoder.destroyForcibly();
        }
    }

    private List<String> decode(Path source, int[] size) {
        return Ffmpeg.command(List.of(ffmpeg, "-v", "error"), Ffmpeg.video(source.toString()), List.of("-an",
                "-vf", "fps=" + FPS + ",scale=" + size[0] + ":" + size[1], "-f", "rawvideo", "-pix_fmt", "bgr24", "-"));
    }

    private static void finish(Process process, String job) throws IOException, InterruptedException {
        if (!process.waitFor(1, TimeUnit.MINUTES)) {
            throw new IOException("ffmpeg " + job + " timed out");
        }
        if (process.exitValue() != 0) {
            throw new IOException("ffmpeg " + job + " exited with status " + process.exitValue());
        }
    }

    /** 프레임 하나를 꽉 채워 읽는다. 프레임 경계에서 끝나면 {@code false}, 중간에서 끝나면 실패다. */
    static boolean readFrame(InputStream in, byte[] frame) throws IOException {
        int read = 0;
        while (read < frame.length) {
            int n = in.read(frame, read, frame.length - read);
            if (n < 0) {
                if (read == 0) {
                    return false;
                }
                throw new IOException("truncated frame");
            }
            read += n;
        }
        return true;
    }

    /** 긴 변을 {@code longSide} 이하로 줄이고 두 변을 짝수로 맞춘다(키우지 않는다). */
    static int[] fit(int width, int height, int longSide) {
        double scale = Math.min(1.0, (double) longSide / Math.max(width, height));
        int w = Math.max(2, (int) Math.round(width * scale) & ~1);
        int h = Math.max(2, (int) Math.round(height * scale) & ~1);
        return new int[] {w, h};
    }

    /** ffprobe 가 {@code width=…}·{@code height=…}·{@code rotation=…} 줄로 답한 크기. 옆으로 누운 영상은 두 변을 바꾼다. */
    static int[] displaySize(String info) throws IOException {
        int width = 0;
        int height = 0;
        long rotation = 0;
        for (String line : info.lines().toList()) {
            String value = line.substring(line.indexOf('=') + 1).strip();
            if (line.startsWith("width=")) {
                width = Integer.parseInt(value);
            } else if (line.startsWith("height=")) {
                height = Integer.parseInt(value);
            } else if (line.startsWith("rotation=")) {
                rotation = Math.round(Double.parseDouble(value));
            }
        }
        if (width <= 0 || height <= 0) {
            throw new IOException("ffprobe returned no video size");
        }
        return Math.abs(rotation) % 180 == 90 ? new int[] {height, width} : new int[] {width, height};
    }

    /**
     * 찾은 얼굴마다 이마부터 턱 바로 아래까지 타원을 잡아 그 안을 부드럽게 흐린다. 타원 가장자리
     * ({@value #FEATHER}) 는 서서히 원본으로 돌아가 칸 모양 경계가 생기지 않고, 목·손은 그대로 둔다.
     * 프레임은 bgr24 이고 제자리에서 바뀐다.
     *
     * @param boxes {x, y, w, h} — 프레임 크기에 대한 비율
     */
    static void blurFaces(byte[] frame, int width, int height, List<double[]> boxes) {
        List<Patch> patches = new ArrayList<>();
        for (double[] box : boxes) {
            double fw = box[2] * width;
            double fh = box[3] * height;
            if (fw <= 0 || fh <= 0) {
                continue;
            }
            double cx = box[0] * width + fw / 2;
            double cy = box[1] * height + fh / 2 - fh * OVAL_LIFT;
            Patch patch = new Patch(List.of(new double[] {cx, cy, fw * OVAL_RX, fh * OVAL_RY}), fw,
                    cx - fw * OVAL_RX, cy - fh * OVAL_RY, cx + fw * OVAL_RX, cy + fh * OVAL_RY);
            // 겹치는 것끼리 묶는다. 멀리 떨어진 얼굴 사이의 빈 곳까지 흐리는 계산을 하지 않는다.
            for (int i = patches.size() - 1; i >= 0; i--) {
                if (patches.get(i).touches(patch)) {
                    patch = patch.with(patches.remove(i));
                    i = patches.size();
                }
            }
            patches.add(patch);
        }
        for (Patch patch : patches) {
            blur(frame, width, height, patch);
        }
    }

    /** 함께 흐리는 타원들과 그것을 두른 사각형(픽셀). */
    private record Patch(List<double[]> ovals, double faceWidth, double left, double top, double right, double bottom) {
        boolean touches(Patch other) {
            return left <= other.right && other.left <= right && top <= other.bottom && other.top <= bottom;
        }

        Patch with(Patch other) {
            List<double[]> both = new ArrayList<>(ovals);
            both.addAll(other.ovals);
            return new Patch(both, Math.max(faceWidth, other.faceWidth), Math.min(left, other.left), Math.min(top, other.top),
                    Math.max(right, other.right), Math.max(bottom, other.bottom));
        }
    }

    private static void blur(byte[] frame, int width, int height, Patch patch) {
        int radius = blurRadius(patch.faceWidth());
        int x0 = clamp((int) Math.floor(patch.left()) - radius, width);
        int x1 = clamp((int) Math.ceil(patch.right()) + radius, width);
        int y0 = clamp((int) Math.floor(patch.top()) - radius, height);
        int y1 = clamp((int) Math.ceil(patch.bottom()) + radius, height);
        if (x1 <= x0 || y1 <= y0) {
            return;
        }
        int w = x1 - x0;
        int h = y1 - y0;
        float[] alpha = new float[w * h];
        boolean any = false;
        for (double[] oval : patch.ovals()) {
            any |= cover(alpha, x0, y0, w, h, oval);
        }
        if (!any) {
            return;
        }
        int[] channel = new int[w * h];
        int[] scratch = new int[w * h];
        for (int c = 0; c < 3; c++) {
            for (int y = 0; y < h; y++) {
                int row = ((y0 + y) * width + x0) * 3 + c;
                for (int x = 0; x < w; x++) {
                    channel[y * w + x] = frame[row + x * 3] & 0xff;
                }
            }
            // 상자 흐림 세 번 ≈ 가우스 흐림
            for (int pass = 0; pass < 3; pass++) {
                blurRows(channel, scratch, w, h, radius);
                blurColumns(scratch, channel, w, h, radius);
            }
            for (int y = 0; y < h; y++) {
                int row = ((y0 + y) * width + x0) * 3 + c;
                for (int x = 0; x < w; x++) {
                    float a = alpha[y * w + x];
                    if (a <= 0) {
                        continue;
                    }
                    int p = row + x * 3;
                    int original = frame[p] & 0xff;
                    frame[p] = (byte) Math.round(original + (channel[y * w + x] - original) * a);
                }
            }
        }
    }

    /**
     * 타원 하나가 덮는 정도를 {@code alpha} 에 더 큰 쪽으로 적는다. 그 타원이 닿는 칸만 본다 — 이어 가리는 자리까지 한 얼굴에 타원이
     * 열 개 넘게 겹치는데, 칸마다 모두 견주면 긴 영상이 시한을 넘긴다.
     */
    private static boolean cover(float[] alpha, int x0, int y0, int w, int h, double[] oval) {
        boolean any = false;
        double solid = (1 - FEATHER) * (1 - FEATHER);
        int top = clamp((int) Math.floor(oval[1] - oval[3]) - y0, h);
        int bottom = clamp((int) Math.ceil(oval[1] + oval[3]) - y0, h);
        for (int y = top; y < bottom; y++) {
            double dy = (y0 + y + 0.5 - oval[1]) / oval[3];
            double reach = 1 - dy * dy;
            if (reach <= 0) {
                continue;
            }
            double half = Math.sqrt(reach) * oval[2];
            int left = clamp((int) Math.floor(oval[0] - half) - x0, w);
            int right = clamp((int) Math.ceil(oval[0] + half) - x0, w);
            for (int x = left; x < right; x++) {
                int at = y * w + x;
                if (alpha[at] == 1) {
                    continue;
                }
                double dx = (x0 + x + 0.5 - oval[0]) / oval[2];
                double square = dx * dx + dy * dy;
                if (square < 1) {
                    double t = square <= solid ? 1 : (1 - Math.sqrt(square)) / FEATHER;
                    alpha[at] = Math.max(alpha[at], (float) (t * t * (3 - 2 * t)));
                    any = true;
                }
            }
        }
        return any;
    }

    /** 가로 상자 흐림. 가장자리 밖은 가장자리 값으로 본다. */
    private static void blurRows(int[] src, int[] dst, int w, int h, int radius) {
        long share = share(radius);
        for (int row = 0; row < w * h; row += w) {
            int sum = 0;
            for (int i = -radius; i <= radius; i++) {
                sum += src[row + Math.clamp(i, 0, w - 1)];
            }
            for (int x = 0; x < w; x++) {
                dst[row + x] = (int) (sum * share >>> 32);
                sum += src[row + Math.min(w - 1, x + radius + 1)] - src[row + Math.max(0, x - radius)];
            }
        }
    }

    /** 세로 상자 흐림. 세로로 훑으면 메모리를 건너뛰며 읽어 느리므로 칸마다 합을 들고 한 줄씩 내려간다. */
    private static void blurColumns(int[] src, int[] dst, int w, int h, int radius) {
        long share = share(radius);
        int[] sums = new int[w];
        for (int i = -radius; i <= radius; i++) {
            int row = Math.clamp(i, 0, h - 1) * w;
            for (int x = 0; x < w; x++) {
                sums[x] += src[row + x];
            }
        }
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int next = Math.min(h - 1, y + radius + 1) * w;
            int past = Math.max(0, y - radius) * w;
            for (int x = 0; x < w; x++) {
                dst[row + x] = (int) (sums[x] * share >>> 32);
                sums[x] += src[next + x] - src[past + x];
            }
        }
    }

    /** 칸 수로 나누기를 곱하기로 바꾼 값(2^32 배). 합이 작아 내림까지 나눗셈과 같다. */
    private static long share(int radius) {
        return (1L << 32) / (2 * radius + 1) + 1;
    }

    /** 흐림 반경(픽셀). 찾은 얼굴 폭에 비례해 해상도가 달라도 흐린 정도가 같다. */
    static int blurRadius(double faceWidth) {
        return Math.max(MIN_RADIUS, (int) Math.round(faceWidth / BLUR_PER_FACE));
    }

    private static int clamp(int value, int limit) {
        return Math.max(0, Math.min(limit, value));
    }

    /**
     * 찾은 얼굴을 프레임마다 펼친다. 프레임 i 는 찾기 시점 s 가 {@code s-LEAD ≤ i ≤ s+HOLD} 인 상자와, 그때 놓친 얼굴의
     * 자리({@link Missed})를 모두 받는다.
     */
    static final class Plan {
        private final Map<Integer, List<double[]>> samples;
        private final List<Missed> missed;

        Plan(Map<Integer, List<double[]>> samples) {
            this.samples = samples;
            this.missed = missed(samples);
        }

        boolean empty() {
            return samples.isEmpty();
        }

        List<double[]> boxes(int frame) {
            List<double[]> boxes = new ArrayList<>();
            int from = frame - HOLD_FRAMES;
            int to = frame + LEAD_FRAMES;
            for (int sample = from - Math.floorMod(from, STRIDE); sample <= to; sample += STRIDE) {
                List<double[]> found = samples.get(sample);
                if (found != null && sample >= from) {
                    boxes.addAll(found);
                }
            }
            for (Missed gap : missed) {
                gap.addTo(boxes, frame);
            }
            return boxes;
        }

        /**
         * 얼굴마다 놓친 구간을 모은다. 찾은 상자는 가장 가까운 얼굴의 것으로 본다. 화면이 비었을 때만 보지 않는 것은, 둘이 나오는
         * 영상에서 한 사람만 놓쳐도 그 사람이 드러나기 때문이다.
         */
        private static List<Missed> missed(Map<Integer, List<double[]>> samples) {
            List<Face> faces = new ArrayList<>();
            for (int at : new TreeSet<>(samples.keySet())) {
                if (faces.stream().anyMatch(Face::steady)) {
                    faces.removeIf(face -> !face.steady() && at - face.last > HOLD_FRAMES);
                }
                List<double[]> found = new ArrayList<>(samples.get(at));
                List<Face> waiting = new ArrayList<>(faces);
                while (!found.isEmpty() && !waiting.isEmpty()) {
                    Face nearest = null;
                    double[] box = null;
                    double distance = Double.POSITIVE_INFINITY;
                    for (Face face : waiting) {
                        for (double[] candidate : found) {
                            double apart = distance(face.box, candidate);
                            if (nearest == null || apart < distance) {
                                nearest = face;
                                box = candidate;
                                distance = apart;
                            }
                        }
                    }
                    nearest.seen(at, box);
                    waiting.remove(nearest);
                    found.remove(box);
                }
                for (double[] box : found) {
                    faces.add(new Face(at, box));
                }
            }
            boolean anySteady = faces.stream().anyMatch(Face::steady);
            List<Missed> missed = new ArrayList<>();
            for (Face face : faces) {
                if (face.steady() || !anySteady) {
                    missed.addAll(face.gaps);
                    missed.add(new Missed(face.last, null, face.box, null));
                }
            }
            return missed;
        }

        /** 두 상자의 가운데가 얼굴 몇 개만큼 떨어졌는가. */
        private static double distance(double[] a, double[] b) {
            double across = (a[0] + a[2] / 2 - b[0] - b[2] / 2) / Math.max(1e-6, Math.max(a[2], b[2]));
            double down = (a[1] + a[3] / 2 - b[1] - b[3] / 2) / Math.max(1e-6, Math.max(a[3], b[3]));
            return Math.hypot(across, down);
        }
    }

    /** 이어서 본 얼굴 하나. */
    private static final class Face {
        private final List<Missed> gaps = new ArrayList<>();
        private int last;
        private double[] box;
        private int samples = 1;

        Face(int first, double[] box) {
            this.last = first;
            this.box = box;
            gaps.add(new Missed(null, first, null, box));
        }

        void seen(int at, double[] found) {
            if (at - last > STRIDE) {
                gaps.add(new Missed(last, at, box, found));
            }
            last = at;
            box = found;
            samples++;
        }

        boolean steady() {
            return samples >= STEADY_SAMPLES;
        }
    }

    /**
     * 얼굴 하나를 놓친 구간. 앞에서 찾은 자리와 뒤에서 찾은 자리, 그 사이를 옮겨 가는 자리를 모두 가린다 — 어느 순간에 움직였는지
     * 모른다. 처음 찾기 전이면 앞이, 마지막으로 찾은 뒤면 뒤가 없다.
     *
     * @param from 마지막으로 찾은 프레임. 처음 찾기 전이면 {@code null}
     * @param to 다시 찾은 프레임. 다시 찾지 못했으면 {@code null}
     */
    private record Missed(Integer from, Integer to, double[] before, double[] after) {
        void addTo(List<double[]> boxes, int frame) {
            if (from != null && frame <= from || to != null && frame >= to) {
                return;
            }
            int since = from == null ? Integer.MAX_VALUE : frame - from;
            int until = to == null ? Integer.MAX_VALUE : to - frame;
            double grow = 1 + GROW * Math.min(1, (double) Math.min(since, until) / HOLD_FRAMES);
            if (before != null) {
                boxes.add(scaled(before, grow));
            }
            if (after != null) {
                boxes.add(scaled(after, grow));
            }
            if (before != null && after != null) {
                double part = (double) since / (to - from);
                double[] between = new double[4];
                for (int i = 0; i < 4; i++) {
                    between[i] = before[i] + (after[i] - before[i]) * part;
                }
                boxes.add(scaled(between, grow));
            }
        }

        private static double[] scaled(double[] box, double by) {
            return new double[] {box[0] - box[2] * (by - 1) / 2, box[1] - box[3] * (by - 1) / 2, box[2] * by, box[3] * by};
        }
    }

    /** 시한이 지나면 프로세스를 끝낸다 — 읽기·쓰기가 막혀 있어도 풀린다. */
    private static final class Watchdog {
        private final Thread thread;

        Watchdog(long deadline, Process... processes) {
            this.thread = Thread.ofVirtual().start(() -> {
                try {
                    long wait = deadline - System.nanoTime();
                    if (wait > 0) {
                        TimeUnit.NANOSECONDS.sleep(wait);
                    }
                    for (Process process : processes) {
                        process.destroyForcibly();
                    }
                } catch (InterruptedException stopped) {
                    // 끝났다 — 일이 시한 안에 마쳤다.
                    Thread.currentThread().interrupt();
                }
            });
        }

        void stop() {
            thread.interrupt();
        }
    }

    private static Process launch(List<String> command) throws IOException {
        return ChildProcess.start(command, ProcessBuilder.Redirect.PIPE);
    }
}
