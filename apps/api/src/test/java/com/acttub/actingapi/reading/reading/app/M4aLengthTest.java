package com.acttub.actingapi.reading.reading.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;

import com.acttub.actingapi.support.M4aFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 녹음기마다 다른 m4a 의 짜임에서 길이를 읽는 것과, 읽을 수 없는 파일을 가려내는 것. */
class M4aLengthTest {
    private static final byte[] SOUND = box("mdat", new byte[3_000]);

    @TempDir
    Path temporary;

    @Test
    void readsTheLengthWhereverTheIndexIs() throws IOException {
        byte[] index = box("moov", box("udta", new byte[40]), header(44_100, 44_100 * 7 + 22_050));
        assertThat(read(box("ftyp", new byte[8]), index, SOUND)).contains(Duration.ofMillis(7_500));
        assertThat(read(box("ftyp", new byte[8]), SOUND, index)).contains(Duration.ofMillis(7_500));
        assertThat(read(M4aFile.of(Duration.ofMillis(180_400), 2_048))).contains(Duration.ofMillis(180_400));
    }

    @Test
    void readsWideSizesAndWideLengths() throws IOException {
        byte[] sound = ByteBuffer.allocate(3_000).putInt(1).put(name("mdat")).putLong(3_000).array();
        byte[] header = box("mvhd", ByteBuffer.allocate(112).putInt(1 << 24).putLong(0).putLong(0).putInt(1_000).putLong(200_000).array());
        assertThat(read(sound, box("moov", header))).contains(Duration.ofSeconds(200));
    }

    @Test
    void filesWithoutAReadableLengthAreEmpty() throws IOException {
        byte[] index = box("moov", header(1_000, 5_000));
        assertThat(read("not an mp4 file".getBytes(StandardCharsets.UTF_8))).isEmpty();
        assertThat(read(new byte[0])).isEmpty();
        assertThat(read(SOUND)).as("목차가 없다").isEmpty();
        assertThat(read(Arrays.copyOf(index, 24))).as("끊긴 파일").isEmpty();
        assertThat(read(box("moov", header(1_000, 5_000), box("mvex", new byte[8])), SOUND)).as("조각으로 나뉜 파일").isEmpty();
        assertThat(read(box("moov", header(1_000, 0)))).as("길이가 0").isEmpty();
        assertThat(read(box("moov", header(1_000, -1)))).as("길이를 모른다고 적힌 파일").isEmpty();
        assertThat(read(box("moov", header(0, 5_000)))).as("1초의 칸 수가 0").isEmpty();
        assertThat(read(ByteBuffer.allocate(64).putInt(4).put(name("free")).array(), index)).as("크기가 머리보다 작은 상자").isEmpty();
    }

    private Optional<Duration> read(byte[]... parts) throws IOException {
        return M4aLength.read(Files.write(temporary.resolve("line.m4a"), join(parts)));
    }

    private static byte[] header(int perSecond, int length) {
        return box("mvhd", ByteBuffer.allocate(100).putInt(0).putInt(0).putInt(0).putInt(perSecond).putInt(length).array());
    }

    private static byte[] box(String type, byte[]... inside) {
        byte[] content = join(inside);
        return ByteBuffer.allocate(8 + content.length).putInt(8 + content.length).put(name(type)).put(content).array();
    }

    private static byte[] name(String type) {
        return type.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] join(byte[]... parts) {
        ByteBuffer all = ByteBuffer.allocate(Arrays.stream(parts).mapToInt(part -> part.length).sum());
        for (byte[] part : parts) all.put(part);
        return all.array();
    }
}
