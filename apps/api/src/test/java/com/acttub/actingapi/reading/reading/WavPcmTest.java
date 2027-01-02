package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class WavPcmTest {
    @Test
    void joinsPcmPiecesIntoOneSignedLittleEndian24KhzMonoWav() {
        byte[] wav = WavPcm.join(List.of(new byte[] {1, 2}, new byte[] {3, 4}));
        assertThat(wav).hasSize(48);
        assertThat(new String(wav, 0, 4)).isEqualTo("RIFF");
        assertThat(new String(wav, 8, 4)).isEqualTo("WAVE");
        ByteBuffer header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        assertThat(header.getInt(24)).isEqualTo(24_000);
        assertThat(header.getShort(22)).isEqualTo((short) 1);
        assertThat(header.getShort(34)).isEqualTo((short) 16);
        assertThat(header.getInt(40)).isEqualTo(4);
        assertThat(wav).endsWith(1, 2, 3, 4);
    }

    @Test
    void clampsDataChunkLongerThanPayload() {
        byte[] wav = wavWith(16_000, new byte[32_000], new byte[0]);
        ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN).putInt(40, -1);

        assertThat(WavPcm.level(wav).length()).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void measuresLengthAndPeak() {
        byte[] pcm = new byte[32_000];
        ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).putShort(100, (short) -16_384).putShort(200, (short) 8_000);

        WavPcm.Level level = WavPcm.level(wavWith(16_000, pcm, chunk("LIST", new byte[] {127, 127})));

        assertThat(level.length()).isEqualTo(Duration.ofSeconds(1));
        assertThat(level.peakDb()).isCloseTo(-6.02, within(0.01));
        assertThat(WavPcm.level(wavWith(16_000, new byte[320], new byte[0])).peakDb()).isEqualTo(Double.NEGATIVE_INFINITY);
    }

    private static byte[] wavWith(int rate, byte[] pcm, byte[] trailing) {
        ByteBuffer fmt = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        fmt.putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes("WAVE".getBytes(StandardCharsets.US_ASCII));
        body.writeBytes(chunk("fmt ", fmt.array()));
        body.writeBytes(chunk("data", pcm));
        body.writeBytes(trailing);
        ByteBuffer riff = ByteBuffer.allocate(8 + body.size()).order(ByteOrder.LITTLE_ENDIAN);
        riff.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(body.size()).put(body.toByteArray());
        return riff.array();
    }

    private static byte[] chunk(String id, byte[] payload) {
        ByteBuffer chunk = ByteBuffer.allocate(8 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
        chunk.put(id.getBytes(StandardCharsets.US_ASCII)).putInt(payload.length).put(payload);
        return chunk.array();
    }
}
