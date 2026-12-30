package com.acttub.actingapi.reading.reading.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Test;

/** BS.1770-4 측정과 -16 LUFS 맞춤(cloud-voice.md 「엔진과 단계」). */
class LoudnessTest {
    private static final int RATE = 24_000;

    @Test
    void aFullScaleSineAt997HzMeasuresLikeTheStandardSays() {
        // BS.1770-4: 997Hz 사인파는 진폭 A 에서 -3.01 + 20·log10(A) LUFS 다.
        for (double amplitude : new double[] {0.5, 0.1, 0.02}) {
            assertThat(Loudness.integrated(sine(997, amplitude, 3.0), RATE)).as("A=%s", amplitude)
                    .isCloseTo(-3.01 + 20 * Math.log10(amplitude), within(0.1));
        }
    }

    @Test
    void normalizedAudioMeasuresMinusSixteenLufs() {
        for (double amplitude : new double[] {0.03, 0.3}) {
            byte[] louder = normalized(sine(440, amplitude, 2.0));
            assertThat(Loudness.integrated(louder, RATE)).as("A=%s", amplitude).isCloseTo(Loudness.TARGET_LUFS, within(0.1));
        }
    }

    @Test
    void aSignalShorterThanOneBlockIsStillMeasured() {
        byte[] louder = normalized(sine(997, 0.05, 0.25));
        assertThat(Loudness.integrated(louder, RATE)).isCloseTo(Loudness.TARGET_LUFS, within(0.1));
    }

    @Test
    void peaksStayAtOrBelowMinusOneDbfsEvenWhenThatLeavesItQuieter() {
        // 아주 조용한 바탕에 짧고 큰 딸깍 소리: -16 LUFS 로 올리면 봉우리가 넘치므로 봉우리 상한에서 멈춘다.
        byte[] pcm = sine(997, 0.01, 2.0);
        ByteBuffer samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 1000; i < 1010; i++) samples.putShort(i * 2, (short) 16_000);
        byte[] louder = normalized(pcm);
        double peakDbfs = 20 * Math.log10(peak(louder) / 32768.0);
        assertThat(peakDbfs).isLessThanOrEqualTo(Loudness.PEAK_CEILING_DBFS + 0.01).isGreaterThan(Loudness.PEAK_CEILING_DBFS - 0.1);
        assertThat(Loudness.integrated(louder, RATE)).isLessThan(Loudness.TARGET_LUFS);
    }

    @Test
    void silenceIsLeftAlone() {
        byte[] silence = new byte[RATE * 2];
        assertThat(normalized(silence)).isEqualTo(silence);
        assertThat(normalized(new byte[0])).isEmpty();
    }

    @Test
    void bytesBeforeTheSoundAreNotTouched() {
        byte[] sound = sine(440, 0.03, 1.0);
        byte[] audio = new byte[6 + sound.length];
        java.util.Arrays.fill(audio, 0, 6, (byte) 9);
        System.arraycopy(sound, 0, audio, 6, sound.length);
        Loudness.normalize(audio, 6, RATE);
        assertThat(java.util.Arrays.copyOf(audio, 6)).containsOnly(9);
        assertThat(java.util.Arrays.copyOfRange(audio, 6, audio.length)).isEqualTo(normalized(sound));
    }

    private static byte[] normalized(byte[] pcm) {
        byte[] audio = pcm.clone();
        Loudness.normalize(audio, 0, RATE);
        return audio;
    }

    private static byte[] sine(double hz, double amplitude, double seconds) {
        int count = (int) (RATE * seconds);
        ByteBuffer out = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) out.putShort((short) Math.round(amplitude * 32767 * Math.sin(2 * Math.PI * hz * i / RATE)));
        return out.array();
    }

    private static int peak(byte[] pcm) {
        ByteBuffer samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        int peak = 0;
        while (samples.remaining() >= 2) peak = Math.max(peak, Math.abs(samples.getShort()));
        return peak;
    }
}
