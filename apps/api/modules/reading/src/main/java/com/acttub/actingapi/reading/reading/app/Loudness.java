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

    /** 소리 크기를 {@link #TARGET_LUFS} 로 맞춘 PCM. 잴 수 없으면(모든 블록이 게이트로 빠짐) 받은 그대로다. */
    static byte[] normalize(byte[] pcm, int rate) {
        double[] samples = samples(pcm);
        double loudness = integrated(samples, rate);
        if (Double.isNaN(loudness)) return pcm;
        double peak = 0;
        for (double sample : samples) peak = Math.max(peak, Math.abs(sample));
        double gainDb = Math.min(TARGET_LUFS - loudness, PEAK_CEILING_DBFS - 20 * Math.log10(peak));
        double gain = Math.pow(10, gainDb / 20);
        ByteBuffer out = ByteBuffer.allocate(samples.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (double sample : samples) {
            long scaled = Math.round(sample * gain * FULL_SCALE);
            out.putShort((short) Math.clamp(scaled, Short.MIN_VALUE, Short.MAX_VALUE));
        }
        return out.array();
    }

    /** 통합 소리 크기(LUFS). 잴 수 없으면 {@link Double#NaN}. */
    static double integrated(byte[] pcm, int rate) {
        return integrated(samples(pcm), rate);
    }

    private static double integrated(double[] samples, int rate) {
        if (samples.length == 0) return Double.NaN;
        double[] weighted = Biquad.highPass(0.5, 38, rate).apply(Biquad.highShelf(4.0, 1 / Math.sqrt(2), 1500, rate).apply(samples));
        double[] powers = blockPowers(weighted, (int) Math.round(BLOCK_SECONDS * rate));
        double absolute = gatedMean(powers, ABSOLUTE_GATE_LUFS);
        if (Double.isNaN(absolute)) return Double.NaN;
        double relative = gatedMean(powers, Math.max(ABSOLUTE_GATE_LUFS, loudness(absolute) + RELATIVE_GATE_LU));
        return Double.isNaN(relative) ? Double.NaN : loudness(relative);
    }

    /** 블록마다 평균 제곱. 블록보다 짧으면 통째로 한 블록이다. */
    private static double[] blockPowers(double[] signal, int block) {
        if (signal.length < block) return new double[] {meanSquare(signal, 0, signal.length)};
        int step = block / STEPS_PER_BLOCK;
        double[] powers = new double[(signal.length - block) / step + 1];
        for (int j = 0; j < powers.length; j++) powers[j] = meanSquare(signal, j * step, j * step + block);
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

    private static double meanSquare(double[] signal, int from, int to) {
        double sum = 0;
        for (int i = from; i < to; i++) sum += signal[i] * signal[i];
        return sum / (to - from);
    }

    private static double[] samples(byte[] pcm) {
        ShortBuffer in = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        double[] samples = new double[in.remaining()];
        for (int i = 0; i < samples.length; i++) samples[i] = in.get(i) / FULL_SCALE;
        return samples;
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

        /** 처음 상태가 0인 직접형 I 로 거른 새 배열. */
        double[] apply(double[] x) {
            double[] y = new double[x.length];
            double x1 = 0, x2 = 0, y1 = 0, y2 = 0;
            for (int n = 0; n < x.length; n++) {
                double out = b0 * x[n] + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
                x2 = x1;
                x1 = x[n];
                y2 = y1;
                y1 = out;
                y[n] = out;
            }
            return y;
        }
    }
}
