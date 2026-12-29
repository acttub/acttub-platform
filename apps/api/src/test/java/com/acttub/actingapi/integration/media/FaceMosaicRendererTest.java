package com.acttub.actingapi.integration.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** 얼굴 모자이크의 타원 흐림·상자 펼치기·크기 맞추기. 검출 모델 없이 실제 OpenCV로 흐린다. */
class FaceMosaicRendererTest {

    /** 3d0b0bde5의 가로·세로 내림 결과. 실제 인물 없이 줄무늬·바둑판·난수로 배경까지 전 바이트를 고정한다. */
    @Test
    void fullFrameMatchesOriginalBlur() throws Exception {
        var gap = new FaceMosaicRenderer.Plan(Map.of(
                0, List.<double[]>of(new double[] {.10, .35, .14, .23}),
                180, List.<double[]>of(new double[] {.71, .35, .14, .23})));
        check("최소 반경", 200, 200, List.of(new double[] {.46, .46, .08, .08}),
                "f0c0a68e119ffdab28c23ef04eb447c60b52fcde1ab59748e26e18c2ab43318a");
        check("중앙", 1280, 720, List.of(new double[] {.375, .25, .25, .5}),
                "83146f6d8c7df214ef84e7037c6e5eb2f285f97d54d26e6007137d881293cbd4");
        check("양 모서리", 1280, 720, List.of(new double[] {-.08, -.07, .25, .45}, new double[] {.89, .82, .2, .33}),
                "4a182df5241bb3e0e1da71dc716e7205e5141ee2e74bfead16ca3ff01150a074");
        check("겹침", 1280, 720, List.of(new double[] {.26, .24, .23, .42}, new double[] {.40, .33, .16, .3}),
                "854d3a894b5d056fd686e605bd839a645b70a4eada2f5f4906275ece7255dbef");
        check("검출 누락", 1280, 720, gap.boxes(90),
                "2d24df68cfae7fa567bfcfe47cdd5765cd7f1fed7f8c3a72f334c009797d288f");
        check("빈 상자", 200, 200, List.of(new double[] {.5, .5, 0, 0}),
                "ed0fb49eee725111964faa34e4c0b77f29e4869985b70796ddd086d2976d2c28");
        check("세로 영상", 720, 1280, List.of(new double[] {.35, .48, .3, .22}),
                "9fb032c3c02488ed41c89d86a52417ddf4f45c6398a611969fb7d97578dbc2dd");
        check("떨어진 두 얼굴", 640, 360, List.of(new double[] {.04, .2, .24, .4}, new double[] {.7, .2, .2, .32}),
                "78989f8788f999daa747faed93725455829260febc36b971ad5b9009d8891a7e");
        check("긴 상자", 640, 360, List.of(new double[] {-.1, .4, 1.2, .05}),
                "dcdd86feeb3bf67849d89c9e72bd70d3c3c2494c746a96fd2e46cea65b80b1fc");
        check("화면보다 큰 상자", 1280, 720, List.of(new double[] {-.15, -.15, 1.3, 1.3}),
                "2af6fd9189cac72a7f490fde44e50a5be9d2b63e7ce3325eefa8ee9719b78497");
        byte[] solid = new byte[64 * 64 * 3];
        Arrays.fill(solid, (byte) 169);
        checkFrame("단색", solid, 64, 64, List.of(new double[] {0, 0, 1, 1}),
                "75bd7c12a4ace9bf0fe58764c53975624f3620226876824d18a5b6590a550eaa");
        solid[0] = 0;
        checkFrame("모서리 한 점", solid, 64, 64, List.of(new double[] {-.2, -.2, .5, .5}),
                "8e9009269733a2e76cb85433f6752ec4d0a4af1838df20eb813d57e156948714");
    }

    private static void check(String name, int width, int height, List<double[]> boxes, String expected) throws Exception {
        byte[] frame = new byte[width * height * 3];
        Random random = new Random(1701);
        for (int i = 0; i < width * height; i++) {
            int x = i % width;
            int y = i / width;
            frame[i * 3] = (byte) (x % 2 * 200);
            frame[i * 3 + 1] = (byte) ((x / 9 + y / 9) % 2 * 255);
            frame[i * 3 + 2] = (byte) random.nextInt(256);
        }
        checkFrame(name, frame, width, height, boxes, expected);
    }

    private static void checkFrame(String name, byte[] frame, int width, int height, List<double[]> boxes, String expected)
            throws Exception {
        FaceMosaicRenderer.blurFaces(frame, width, height, boxes);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(frame));
        assertThat(hash).as(name).isEqualTo(expected);
    }

    @Test void blurFacesSoftensTheFaceOvalAndLeavesTheNeckAndBackgroundAlone() {
        int width = 200;
        int height = 200;
        byte[] frame = stripes(width, height);
        // 얼굴 상자 (80,80)~(120,120). 타원 중심 (100,96), 반지름 가로 24.8·세로 27.2 — 위 69, 아래 123.
        FaceMosaicRenderer.blurFaces(frame, width, height, List.<double[]>of(new double[] {0.4, 0.4, 0.2, 0.2}));
        assertThat(pixel(frame, width, 100, 100)).isBetween(80, 120);  // 얼굴 가운데는 흐려진다
        assertThat(pixel(frame, width, 100, 76)).isBetween(80, 120);   // 이마도
        assertThat(pixel(frame, width, 100, 132)).isIn(0, 200);        // 턱 아래 목은 그대로
        assertThat(pixel(frame, width, 70, 100)).isIn(0, 200);         // 옆 배경도 그대로
        assertThat(pixel(frame, width, 100, 60)).isIn(0, 200);         // 머리 위도
    }

    @Test void blurFacesFadesAtTheOvalEdgeInsteadOfACutLine() {
        int width = 200;
        int height = 200;
        byte[] frame = stripes(width, height);
        FaceMosaicRenderer.blurFaces(frame, width, height, List.<double[]>of(new double[] {0.4, 0.4, 0.2, 0.2}));
        // 가장자리 띠(가로 76~79)는 원본과 흐림 사이 — 줄무늬가 남되 줄어든다.
        int edge = Math.abs(pixel(frame, width, 77, 96) - pixel(frame, width, 78, 96));
        assertThat(edge).isGreaterThan(0).isLessThan(200);
    }

    @Test void blurRadiusFollowsTheFaceWidth() {
        for (int faceWidth : new int[] {60, 120, 240, 480}) {
            assertThat(faceWidth / (double) FaceMosaicRenderer.blurRadius(faceWidth)).isBetween(6.0, 8.0);
        }
        assertThat(FaceMosaicRenderer.blurRadius(10)).isEqualTo(FaceMosaicRenderer.MIN_RADIUS);
    }

    @Test void blurFacesClipsAtTheFrameEdgeAndIgnoresEmptyBoxes() {
        byte[] frame = new byte[10 * 10 * 3];
        FaceMosaicRenderer.blurFaces(frame, 10, 10, List.<double[]>of(new double[] {-0.5, 0.8, 2.0, 0.9}));
        FaceMosaicRenderer.blurFaces(frame, 10, 10, List.<double[]>of(new double[] {0.5, 0.5, 0, 0}));
        FaceMosaicRenderer.blurFaces(frame, 10, 10, List.of());
        assertThat(frame).hasSize(300);
    }

    private static byte[] stripes(int width, int height) {
        byte[] frame = new byte[width * height * 3];
        // 세로 줄무늬 — 흐리면 줄무늬가 사라져 중간값이 된다.
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int p = (y * width + x) * 3;
                byte v = (byte) (x % 2 == 0 ? 0 : 200);
                frame[p] = v; frame[p + 1] = v; frame[p + 2] = v;
            }
        }
        return frame;
    }

    @Test void aFaceStaysCoveredBeforeItIsFirstFoundAndAfterItIsLastFound() {
        var plan = new FaceMosaicRenderer.Plan(Map.of(300, List.<double[]>of(LEFT)));
        assertThat(plan.empty()).isFalse();
        for (int frame : new int[] {0, 150, 299, 300, 301, 330, 331, 5_000}) {
            assertThat(covers(plan, frame, LEFT)).as("프레임 %d", frame).isTrue();
        }
        assertThat(new FaceMosaicRenderer.Plan(Map.of()).empty()).isTrue();
        assertThat(new FaceMosaicRenderer.Plan(Map.of()).boxes(10)).isEmpty();
    }

    /** 놓친 사이에 언제 움직였는지 모르므로 앞자리와 뒷자리, 그 사이를 모두 가린다. */
    @Test void whileAFaceIsLostBothEndsAndTheWayBetweenStayCovered() {
        Map<Integer, List<double[]>> samples = seen(0, 60, LEFT);
        samples.putAll(seen(240, 300, RIGHT));
        var plan = new FaceMosaicRenderer.Plan(samples);

        for (int frame = 61; frame < 240; frame++) {
            assertThat(covers(plan, frame, LEFT)).as("앞자리, 프레임 %d", frame).isTrue();
            assertThat(covers(plan, frame, RIGHT)).as("뒷자리, 프레임 %d", frame).isTrue();
        }
        assertThat(covers(plan, 150, new double[] {0.45, 0.3, 0.1, 0.1})).as("가운데를 지날 때").isTrue();
        assertThat(plan.boxes(150)).as("오래 놓친 자리는 조금 크게 가린다").anySatisfy(box -> assertThat(box[2]).isGreaterThan(0.12));
        assertThat(covers(plan, 299, LEFT)).as("다시 찾은 뒤에는 옛자리를 가리지 않는다").isFalse();
    }

    @Test void whenOneOfTwoFacesIsLostThatOneStaysCovered() {
        Map<Integer, List<double[]>> samples = seen(0, 600, LEFT);
        seen(0, 90, RIGHT).forEach((at, boxes) -> samples.merge(at, boxes, FaceMosaicRendererTest::both));
        seen(300, 390, RIGHT).forEach((at, boxes) -> samples.merge(at, boxes, FaceMosaicRendererTest::both));
        var plan = new FaceMosaicRenderer.Plan(samples);

        for (int frame = 0; frame <= 600; frame++) {
            assertThat(covers(plan, frame, LEFT)).as("보이는 얼굴, 프레임 %d", frame).isTrue();
            assertThat(covers(plan, frame, RIGHT)).as("놓친 얼굴, 프레임 %d", frame).isTrue();
        }
    }

    @Test void aPatternMistakenForAFaceOnceDoesNotStayCoveredForTheWholeVideo() {
        Map<Integer, List<double[]>> samples = seen(0, 600, LEFT);
        samples.merge(300, List.<double[]>of(RIGHT), FaceMosaicRendererTest::both);
        var plan = new FaceMosaicRenderer.Plan(samples);

        assertThat(covers(plan, 300, RIGHT)).isTrue();
        assertThat(covers(plan, 100, RIGHT)).isFalse();
        assertThat(covers(plan, 500, RIGHT)).isFalse();
    }

    private static final double[] LEFT = {0.1, 0.3, 0.1, 0.1};
    private static final double[] RIGHT = {0.8, 0.3, 0.1, 0.1};

    private static Map<Integer, List<double[]>> seen(int from, int to, double[] box) {
        Map<Integer, List<double[]>> samples = new HashMap<>();
        for (int at = from; at <= to; at += FaceMosaicRenderer.STRIDE) {
            samples.put(at, List.<double[]>of(box));
        }
        return samples;
    }

    private static List<double[]> both(List<double[]> one, List<double[]> other) {
        return List.of(one.getFirst(), other.getFirst());
    }

    /** 얼굴 상자 전체를 덮는 자리가 하나라도 있는가. */
    private static boolean covers(FaceMosaicRenderer.Plan plan, int frame, double[] face) {
        return plan.boxes(frame).stream().anyMatch(box -> box[0] <= face[0] + 1e-9 && box[1] <= face[1] + 1e-9
                && box[0] + box[2] >= face[0] + face[2] - 1e-9 && box[1] + box[3] >= face[1] + face[3] - 1e-9);
    }

    @Test void facesFarApartAreBlurredWithoutTouchingWhatIsBetween() {
        byte[] frame = stripes(400, 200);
        FaceMosaicRenderer.blurFaces(frame, 400, 200, List.of(new double[] {0.05, 0.4, 0.1, 0.2}, new double[] {0.8, 0.4, 0.1, 0.2}));
        assertThat(pixel(frame, 400, 40, 96)).isBetween(80, 120);
        assertThat(pixel(frame, 400, 340, 96)).isBetween(80, 120);
        assertThat(pixel(frame, 400, 200, 96)).isIn(0, 200);
    }

    @Test void planUnionsNeighbouringDetectionsSoAMovingFaceStaysCovered() {
        var plan = new FaceMosaicRenderer.Plan(Map.of(
                0, List.<double[]>of(new double[] {0.1, 0.1, 0.1, 0.1}),
                3, List.<double[]>of(new double[] {0.2, 0.1, 0.1, 0.1})));
        assertThat(plan.boxes(1)).hasSizeGreaterThanOrEqualTo(2);
    }

    @Test void fitKeepsEvenSidesAndNeverUpscales() {
        assertThat(FaceMosaicRenderer.fit(720, 1280, 1280)).containsExactly(720, 1280);
        assertThat(FaceMosaicRenderer.fit(1080, 1920, 640)).containsExactly(360, 640);
        assertThat(FaceMosaicRenderer.fit(721, 1281, 640)).containsExactly(360, 640);
        assertThat(FaceMosaicRenderer.fit(320, 240, 1280)).containsExactly(320, 240);
    }

    @Test void displaySizeFollowsTheRotationAndNeedsAVideo() throws IOException {
        assertThat(FaceMosaicRenderer.displaySize("width=720\nheight=1280\n")).containsExactly(720, 1280);
        assertThat(FaceMosaicRenderer.displaySize("width=1280\nheight=720\nrotation=-90\n")).containsExactly(720, 1280);
        assertThat(FaceMosaicRenderer.displaySize("width=1280\nheight=720\nrotation=180\n")).containsExactly(1280, 720);
        assertThatThrownBy(() -> FaceMosaicRenderer.displaySize("")).isInstanceOf(IOException.class);
    }

    @Test void readFrameStopsAtABoundaryAndRejectsATruncatedFrame() throws IOException {
        byte[] frame = new byte[4];
        var whole = new ByteArrayInputStream(new byte[8]);
        assertThat(FaceMosaicRenderer.readFrame(whole, frame)).isTrue();
        assertThat(FaceMosaicRenderer.readFrame(whole, frame)).isTrue();
        assertThat(FaceMosaicRenderer.readFrame(whole, frame)).isFalse();
        var truncated = new ByteArrayInputStream(new byte[6]);
        assertThat(FaceMosaicRenderer.readFrame(truncated, frame)).isTrue();
        assertThatThrownBy(() -> FaceMosaicRenderer.readFrame(truncated, frame)).isInstanceOf(IOException.class);
    }

    @Test void renderWithoutFfmpegRefusesAndIsUnavailable() {
        var renderer = new FaceMosaicRenderer(() -> (bgr, w, h) -> List.of(), command -> {
            throw new IOException("no process");
        }, null, java.time.Duration.ofMinutes(1));
        assertThat(renderer.available()).isFalse();
        assertThatThrownBy(() -> renderer.render(java.nio.file.Path.of("x"))).isInstanceOf(IllegalStateException.class);
    }

    @Test void aRenderPastItsTimeLimitIsTimedOutAndAnyOtherFailureIsNot() {
        FaceMosaicRenderer.Launcher slow = command -> new ProcessBuilder("sleep", "30").start();
        FaceMosaicRenderer.Launcher broken = command -> new ProcessBuilder("false").start();
        assertThatThrownBy(() -> new FaceMosaicRenderer(() -> (bgr, w, h) -> List.of(), slow, "ffmpeg", java.time.Duration.ofMillis(200))
                .render(java.nio.file.Path.of("x"))).isInstanceOf(FaceMosaicRenderer.TimedOut.class);
        assertThatThrownBy(() -> new FaceMosaicRenderer(() -> (bgr, w, h) -> List.of(), broken, "ffmpeg", java.time.Duration.ofMinutes(1))
                .render(java.nio.file.Path.of("x"))).isInstanceOf(IOException.class).isNotInstanceOf(FaceMosaicRenderer.TimedOut.class);
    }

    private static int pixel(byte[] frame, int width, int x, int y) {
        return frame[(y * width + x) * 3] & 0xff;
    }
}
