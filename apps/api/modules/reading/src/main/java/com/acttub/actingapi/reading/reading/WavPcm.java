package com.acttub.actingapi.reading.reading;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/** 16bit·mono WAV. 나눠 만든 24kHz PCM 을 재생할 WAV 한 벌로 잇고, 녹음에서 뽑은 WAV 의 길이와 크기를 잰다. */
final class WavPcm {
    /** 소리가 시작하는 자리. 앞은 WAV 머리다. */
    static final int HEADER_BYTES = 44;
    /** 단계가 주는 PCM 과 잇는 WAV 의 표본 수. */
    static final int RATE = 24_000;

    /** WAV 안에서 소리만 있는 구간. */
    private record Sound(int from, int bytes, int rate) {}

    private WavPcm() {}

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

    private static Sound sound(byte[] wav) {
        ByteBuffer in = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        int rate = RATE;
        int at = 12;
        while (at + 8 <= wav.length) {
            String id = new String(wav, at, 4, StandardCharsets.US_ASCII);
            long size = Integer.toUnsignedLong(in.getInt(at + 4));
            int body = at + 8;
            if (id.equals("fmt ") && body + 8 <= wav.length) rate = in.getInt(body + 4);
            if (id.equals("data")) return new Sound(body, (int) Math.min(wav.length, body + size) - body, rate);
            long next = body + size + (size & 1);
            if (next > wav.length) break;
            at = (int) next;
        }
        throw new IllegalStateException("WAV has no data chunk");
    }

    /** 나눠 만든 PCM 조각을 차례로 이은 WAV 한 벌. */
    static byte[] join(List<byte[]> parts) {
        ByteBuffer wav = header(parts.stream().mapToInt(part -> part.length).sum());
        parts.forEach(wav::put);
        return wav.array();
    }

    /** 16bit·mono PCM {@code bytes} 가 들어갈 WAV. 머리까지 적혀 있고 소리 자리는 비어 있다. */
    private static ByteBuffer header(int bytes) {
        ByteBuffer wav = ByteBuffer.allocate(HEADER_BYTES + bytes).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + bytes);
        wav.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1);
        wav.putShort((short) 1).putInt(RATE).putInt(RATE * 2).putShort((short) 2).putShort((short) 16);
        wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(bytes);
        return wav;
    }
}
