package com.acttub.actingapi.reading.reading.app;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * S3 Pro 음성의 소리 크기를 맞춘다(cloud-voice.md 「엔진과 단계」). 크기는 ITU-R BS.1770-4 통합 소리 크기(LUFS)다 — K 가중
 * 필터(pyloudnorm 과 같은 RBJ 바이쿼드 두 개), 400ms 블록을 75% 겹쳐 재고, 절대 게이트 -70 LUFS 와 상대 게이트 -10 LU 로 조용한
 * 블록을 뺀다. 400ms 보다 짧은 소리는 통째로 한 블록이다. 소리는 16bit·mono PCM(리틀 엔디언)이다.
 */
final class Loudness {
    /** 맞출 소리 크기. 리소스의 S3 Pro 샘플(scripts/voice-samples/normalize_fish_samples.sh)도 같은 값이다. */
    static final int TARGET_LUFS = -16;
    /** 맞춘 소리의 표본 봉우리 상한. 넘으면 그만큼 덜 키운다. */
    static final int PEAK_CEILING_DBFS = -1;

    private static final double BLOCK_SECONDS = 0.4;
    /** 블록이 75% 겹친다 — 한 칸은 블록의 4분의 1이다. */
    private static final int STEPS_PER_BLOCK = 4;
    private static final double ABSOLUTE_GATE_LUFS = -70;
    private static final double RELATIVE_GATE_LU = -10;
    private static final double FULL_SCALE = 32768.0;

    private Loudness() {}

    /** {@code audio} 의 {@code from} 뒤 PCM 을 제자리에서 {@link #TARGET_LUFS} 로 맞춘다. 잴 수 없으면(모든 블록이 게이트로 빠짐) 그대로 둔다. */
    static void normalize(byte[] audio, int from, int rate) {
        ShortBuffer samples = samples(audio, from);
        double loudness = integrated(samples, rate);
        if (Double.isNaN(loudness)) return;
        double peak = 0;
        for (int i = 0; i < samples.limit(); i++) peak = Math.max(peak, Math.abs(samples.get(i) / FULL_SCALE));
        double gainDb = Math.min(TARGET_LUFS - loudness, PEAK_CEILING_DBFS - 20 * Math.log10(peak));
        double gain = Math.pow(10, gainDb / 20);
        for (int i = 0; i < samples.limit(); i++) {
            long scaled = Math.round(samples.get(i) / FULL_SCALE * gain * FULL_SCALE);
            samples.put(i, (short) Math.clamp(scaled, Short.MIN_VALUE, Short.MAX_VALUE));
        }
    }

    /** 통합 소리 크기(LUFS). 잴 수 없으면 {@link Double#NaN}. */
    static double integrated(byte[] pcm, int rate) {
        return integrated(samples(pcm, 0), rate);
    }

    private static double integrated(ShortBuffer samples, int rate) {
        if (samples.limit() == 0) return Double.NaN;
        double[] powers = blockPowers(samples, (int) Math.round(BLOCK_SECONDS * rate), rate);
        double absolute = gatedMean(powers, ABSOLUTE_GATE_LUFS);
        if (Double.isNaN(absolute)) return Double.NaN;
        double relative = gatedMean(powers, Math.max(ABSOLUTE_GATE_LUFS, loudness(absolute) + RELATIVE_GATE_LU));
        return Double.isNaN(relative) ? Double.NaN : loudness(relative);
    }

    /**
     * K 가중 필터를 지난 소리의 블록마다 평균 제곱. 블록보다 짧으면 통째로 한 블록이다. 거른 소리는 마지막 한 블록만 들고 있어
     * 긴 줄도 메모리를 더 쓰지 않는다.
     */
    private static double[] blockPowers(ShortBuffer samples, int block, int rate) {
        int length = samples.limit();
        int size = Math.min(block, length);
        int step = block / STEPS_PER_BLOCK;
        double[] powers = new double[(length - size) / step + 1];
        double[] last = new double[size];
        Filter shelf = new Filter(Biquad.highShelf(4.0, 1 / Math.sqrt(2), 1500, rate));
        Filter pass = new Filter(Biquad.highPass(0.5, 38, rate));
        for (int n = 0, filled = 0; n < length; n++) {
            last[n % size] = pass.next(shelf.next(samples.get(n) / FULL_SCALE));
            if (n + 1 >= size && (n + 1 - size) % step == 0) powers[filled++] = meanSquare(last, (n + 1) % size);
        }
        return powers;
    }

    /** 소리 크기가 {@code gate} 보다 큰 블록들의 평균 제곱. 없으면 {@link Double#NaN}. */
    private static double gatedMean(double[] powers, double gate) {
        double sum = 0;
        int count = 0;
        for (double power : powers) {
            if (loudness(power) > gate) {
                sum += power;
                count++;
            }
        }
        return count == 0 ? Double.NaN : sum / count;
    }

    private static double loudness(double meanSquare) {
        return -0.691 + 10 * Math.log10(meanSquare);
    }

    /** 가장 오래된 표본이 {@code oldest} 에 있는 고리의 평균 제곱. 들어온 차례로 더한다. */
    private static double meanSquare(double[] ring, int oldest) {
        double sum = 0;
        for (int i = oldest; i < ring.length; i++) sum += ring[i] * ring[i];
        for (int i = 0; i < oldest; i++) sum += ring[i] * ring[i];
        return sum / ring.length;
    }

    private static ShortBuffer samples(byte[] audio, int from) {
        return ByteBuffer.wrap(audio, from, audio.length - from).slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
    }

    /** RBJ 오디오 EQ 요리책의 2차 필터. 계수는 a0 로 나눠 둔다. */
    private record Biquad(double b0, double b1, double b2, double a1, double a2) {

        static Biquad highShelf(double gainDb, double q, double frequency, int rate) {
            double a = Math.pow(10, gainDb / 40);
            double w0 = 2 * Math.PI * frequency / rate;
            double cos = Math.cos(w0);
            double shelf = 2 * Math.sqrt(a) * Math.sin(w0) / (2 * q);
            double a0 = (a + 1) - (a - 1) * cos + shelf;
            return new Biquad(
                    a * ((a + 1) + (a - 1) * cos + shelf) / a0,
                    -2 * a * ((a - 1) + (a + 1) * cos) / a0,
                    a * ((a + 1) + (a - 1) * cos - shelf) / a0,
                    2 * ((a - 1) - (a + 1) * cos) / a0,
                    ((a + 1) - (a - 1) * cos - shelf) / a0);
        }

        static Biquad highPass(double q, double frequency, int rate) {
            double w0 = 2 * Math.PI * frequency / rate;
            double cos = Math.cos(w0);
            double alpha = Math.sin(w0) / (2 * q);
            double a0 = 1 + alpha;
            return new Biquad((1 + cos) / 2 / a0, -(1 + cos) / a0, (1 + cos) / 2 / a0, -2 * cos / a0, (1 - alpha) / a0);
        }
    }

    /** 표본을 하나씩 거르는 직접형 I. 처음 상태는 0이다. */
    private static final class Filter {
        private final Biquad by;
        private double x1, x2, y1, y2;

        Filter(Biquad by) {
            this.by = by;
        }

        double next(double x) {
            double y = by.b0 * x + by.b1 * x1 + by.b2 * x2 - by.a1 * y1 - by.a2 * y2;
            x2 = x1;
            x1 = x;
            y2 = y1;
            y1 = y;
            return y;
        }
    }
}
