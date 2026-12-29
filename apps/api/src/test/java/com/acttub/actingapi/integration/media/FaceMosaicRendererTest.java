package com.acttub.actingapi.integration.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 얼굴 모자이크의 순수 계산 — 타원 흐림·상자 펼치기·크기 맞추기. ffmpeg·네이티브 없이 돈다. */
class FaceMosaicRendererTest {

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
