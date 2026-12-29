package com.acttub.actingapi.reading.reading.app;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/**
 * 합성 결과를 재생할 WAV 한 벌로 만든다. 모델이 PCM(16bit·mono·24kHz)만 주면 머리를 씌우고,
 * 이미 WAV를 주면(gemini-3.8-flash-tts — 끝에 C2PA 출처 덩어리가 붙는다) {@code data} 덩어리만 꺼내
 * 다시 싼다. 그대로 싸면 안쪽 머리와 C2PA가 소리로 재생돼 틱·지지직 소리가 난다.
 */
public final class WavPcm {
    /** 소리가 시작하는 자리. 앞은 WAV 머리다. */
    static final int HEADER_BYTES = 44;
    private static final int DEFAULT_RATE = 24_000;

    /** {@code audio} 안에서 소리만 있는 구간. */
    private record Sound(byte[] audio, int from, int bytes, int rate) {}

    private WavPcm() {}

    public static byte[] wrap(byte[] audio) {
        return join(List.of(audio));
    }

    /**
     * @param length 소리의 길이
     * @param peakDb 가장 큰 순간값(dBFS). 완전한 무음이면 {@link Double#NEGATIVE_INFINITY}
     */
    public record Level(Duration length, double peakDb) {}

    /** 16bit·mono WAV 의 길이와 크기를 잰다. */
    public static Level level(byte[] wav) {
        Sound sound = sound(wav);
        ByteBuffer samples = ByteBuffer.wrap(wav, sound.from, sound.bytes).order(ByteOrder.LITTLE_ENDIAN);
        int peak = 0;
        while (samples.remaining() >= 2) peak = Math.max(peak, Math.abs((int) samples.getShort()));
        return new Level(Duration.ofMillis(sound.bytes / 2 * 1000L / sound.rate), 20 * Math.log10(peak / 32768.0));
    }

    private static Sound sound(byte[] audio) {
        if (!isRiffWave(audio)) return new Sound(audio, 0, audio.length, DEFAULT_RATE);
        ByteBuffer in = ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN);
        int rate = DEFAULT_RATE;
        int at = 12;
        while (at + 8 <= audio.length) {
            String id = new String(audio, at, 4, StandardCharsets.US_ASCII);
            long size = Integer.toUnsignedLong(in.getInt(at + 4));
            int body = at + 8;
            if (id.equals("fmt ") && body + 8 <= audio.length) rate = in.getInt(body + 4);
            if (id.equals("data")) return new Sound(audio, body, (int) Math.min(audio.length, body + size) - body, rate);
            long next = body + size + (size & 1);
            if (next > audio.length) break;
            at = (int) next;
        }
        throw new IllegalStateException("synthesized WAV has no data chunk");
    }

    /** 나눠 만든 조각들의 소리 부분만 차례로 이은 WAV 한 벌. 조각의 샘플레이트가 다르면 잇지 않는다. */
    public static byte[] join(List<byte[]> audios) {
        List<Sound> sounds = audios.stream().map(WavPcm::sound).toList();
        int rate = sounds.getFirst().rate;
        if (sounds.stream().anyMatch(sound -> sound.rate != rate)) {
            throw new IllegalStateException("synthesized chunks differ in sample rate");
        }
        ByteBuffer wav = header(sounds.stream().mapToInt(Sound::bytes).sum(), rate);
        for (Sound sound : sounds) wav.put(sound.audio, sound.from, sound.bytes);
        return wav.array();
    }

    private static boolean isRiffWave(byte[] audio) {
        return audio.length >= 12
                && new String(audio, 0, 4, StandardCharsets.US_ASCII).equals("RIFF")
                && new String(audio, 8, 4, StandardCharsets.US_ASCII).equals("WAVE");
    }

    /** 16bit·mono PCM {@code bytes} 가 들어갈 WAV. 머리까지 적혀 있고 소리 자리는 비어 있다. */
    private static ByteBuffer header(int bytes, int rate) {
        ByteBuffer wav = ByteBuffer.allocate(HEADER_BYTES + bytes).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + bytes);
        wav.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1);
        wav.putShort((short) 1).putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(bytes);
        return wav;
    }
}
