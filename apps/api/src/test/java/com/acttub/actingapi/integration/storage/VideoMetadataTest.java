package com.acttub.actingapi.integration.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import com.acttub.actingapi.integration.storage.VideoMetadata.Unreadable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 영상에서 촬영 정보만 지우고 그림과 소리는 그대로 두는가. {@code phone.mov} 는 위치를 시간에 따라 적은 트랙도 갖고 있다. */
class VideoMetadataTest {
    @TempDir
    Path directory;

    @ParameterizedTest
    @CsvSource({"phone.mp4,loci", "phone.mov,37.5"})
    void theLocationIsGoneAndPicturesAndSoundStayTheSame(String name, String location) throws Exception {
        byte[] original = file(name);
        assertThat(text(original)).contains(location);

        byte[] cleaned = cleaned(original);

        assertThat(cleaned).hasSameSizeAs(original);
        assertThat(text(cleaned)).doesNotContain(location, "FakeNote", "ISO6709");
        assertThat(find(cleaned).isEmpty()).as("한 번 지운 영상은 다시 고칠 것이 없다").isTrue();
        assumeTrue(ffmpegAvailable(), "ffmpeg 가 없어 그림과 소리는 견주지 않는다");
        assertThat(frames(cleaned)).isNotBlank().isEqualTo(frames(original));
        assertThat(probe(cleaned)).as("돌아간 방향").isEqualTo(probe(original));
    }

    /** 큰 영상은 조각으로 나눠 고친 조각만 다시 올린다. 어디서 잘려도 한 번에 고친 것과 같아야 한다. */
    @ParameterizedTest
    @ValueSource(ints = {1, 7, 1_000, 4_096})
    void editingPieceByPieceGivesTheSameFile(int size) throws Exception {
        byte[] original = file("phone.mov");
        VideoMetadata found = find(original);
        var joined = new ByteArrayOutputStream();
        for (int from = 0; from < original.length; from += size) {
            byte[] piece = Arrays.copyOfRange(original, from, Math.min(original.length, from + size));
            byte[] before = piece.clone();
            found.apply(piece, from);
            if (!found.touches(from, from + piece.length)) {
                assertThat(piece).as("고칠 것이 없다고 한 조각은 그대로다").isEqualTo(before);
            }
            joined.write(piece);
        }
        assertThat(joined.toByteArray()).isEqualTo(cleaned(original));
    }

    /** 폰이 늘 함께 적는 트랙은 지우되, 위치가 없는 값까지 덮으려고 파일 전체를 다시 올리지는 않는다. */
    @Test
    void aTimedTrackWithoutALocationIsRemovedButItsValuesAreNotRewritten() throws Exception {
        byte[] original = replaced(file("phone.mov"), "location", "someinfo");

        byte[] cleaned = cleaned(original);

        assertThat(text(cleaned)).doesNotContain("mebx").contains("+37.5099");
    }

    @Test
    void unknownAndTrailingBoxesAreRemovedWhereverTheyAre() throws Exception {
        byte[] plain = cleaned(file("phone.mp4"));
        byte[] original = joined(plain, box("uuid", ascii("GPS 37.5665")), box("sefd", ascii("37.5665")), new byte[] {'3', '7', '.'});

        byte[] cleaned = cleaned(original);

        assertThat(cleaned).hasSameSizeAs(original).startsWith(plain);
        assertThat(text(cleaned)).doesNotContain("37.");
    }

    /** 무엇이 적혔는지 알 수 없는 파일은 고쳤다고 하지 않는다. */
    @Test
    void aFileThatCannotBeReadIsRefused() throws Exception {
        byte[] video = file("phone.mov");
        int index = text(video).indexOf("moov") - 4;
        assertThat(index).isPositive();
        List<byte[]> broken = List.of(
                new byte[0],
                ascii("not a video at all"),
                Arrays.copyOf(video, index),
                Arrays.copyOf(video, video.length - 100),
                joined(box("ftyp", ascii("isom")), box("moov", box("cmov", new byte[20]))),
                joined(box("ftyp", ascii("isom")), box("moov", box("trak", box("tkhd", new byte[84])))),
                joined(box("moov", new byte[0]), box("mdat", new byte[4]), new byte[] {0, 0, 0, 3, 'u', 'u', 'i', 'd'}),
                joined(box("moov", box("mvex", new byte[8]), timed(new int[] {0}, 4)), box("mdat", new byte[64])));
        for (byte[] file : broken) {
            assertThatThrownBy(() -> find(file)).isInstanceOf(Unreadable.class);
        }
    }

    /** 끊긴 그림 자료는 앞부분이 재생되므로 받는다. */
    @Test
    void aFileWhosePicturesAreCutShortIsStillAccepted() throws Exception {
        byte[] video = joined(box("ftyp", ascii("isom")), box("moov", box("udta", ascii("37.5665"))),
                ByteBuffer.allocate(20).putInt(1_000_000).put(ascii("mdat")).array());

        assertThat(text(cleaned(video))).doesNotContain("37.5665").contains("mdat");
    }

    /** 그림 자료를 1MB 가 넘는 조각 여럿으로 나눠 적은 영상도 정상이다. */
    @Test
    void aFileWithManyLargeFragmentsIsAccepted() throws Exception {
        var video = new ByteArrayOutputStream();
        video.writeBytes(box("ftyp", ascii("isom")));
        video.writeBytes(box("moov", box("mvex", new byte[8]), box("udta", ascii("37.5665"))));
        byte[] fragment = joined(box("moof", new byte[8]), box("mdat", new byte[VideoMetadata.WINDOW]));
        for (int i = 0; i < VideoMetadata.MAX_READS + 8; i++) {
            video.writeBytes(fragment);
        }

        assertThat(text(cleaned(video.toByteArray()))).doesNotContain("37.5665").contains("moof");
    }

    /** 상자 크기를 64비트로 적은 큰 영상. */
    @Test
    void aFileLargerThanFourGigabytesIsReadByOffsetsOnly() throws Exception {
        long pictures = 5L * 1024 * 1024 * 1024;
        byte[] front = joined(box("ftyp", ascii("isom")), ByteBuffer.allocate(16).putInt(1).put(ascii("mdat")).putLong(pictures).array());
        byte[] index = box("moov", box("udta", ascii("37.5665")));
        long at = front.length - 16 + pictures;

        VideoMetadata found = VideoMetadata.find(at + index.length, new byte[0], (offset, length) -> offset < at
                ? Arrays.copyOf(Arrays.copyOfRange(front, (int) Math.min(offset, front.length), front.length), length)
                : Arrays.copyOfRange(index, (int) (offset - at), (int) (offset - at) + length));

        assertThat(found.touches(0, at)).isFalse();
        found.apply(index, at);
        assertThat(text(index)).contains("free").doesNotContain("37.5665");
    }

    /** 표와 상자를 마음대로 적은 파일에도 오래 매이지 않는다. */
    @ParameterizedTest
    @EnumSource
    void theWorstFileEndsWithinASecond(Worst worst) {
        byte[] file = worst.file();
        assertTimeoutPreemptively(Duration.ofSeconds(worst == Worst.MANY_PLACES ? 3 : 1), () -> {
            try {
                find(file).apply(file, 0);
            } catch (Unreadable refused) {
                // 거절하는 것도 끝난 것이다.
            }
        });
    }

    enum Worst {
        MANY_SMALL_BOXES {
            @Override byte[] file() {
                byte[] boxes = new byte[LARGE];
                for (int i = 0; i + 8 <= boxes.length; i += 8) {
                    boxes[i + 3] = 8;
                }
                return joined(box("moov", boxes));
            }
        },
        MANY_TOP_BOXES {
            @Override byte[] file() {
                byte[] boxes = new byte[LARGE];
                for (int i = 0; i + 8 <= boxes.length; i += 8) {
                    boxes[i + 3] = 8;
                }
                return joined(box("moov", new byte[0]), boxes);
            }
        },
        MANY_TRACKS_SHARING_ONE_TABLE {
            @Override byte[] file() {
                var tracks = new ByteArrayOutputStream();
                byte[] track = timed(new int[] {0}, 1);
                // 표의 줄 수를 상자보다 크게 적어 뒤의 상자들까지 표로 읽게 한다.
                ByteBuffer.wrap(track).putInt(text(track).indexOf("stsz") + 12, 3_000_000).putInt(text(track).indexOf("stsz") + 8, 0);
                for (int i = 0; i < 1_000; i++) {
                    tracks.writeBytes(track);
                }
                tracks.writeBytes(box("free", new byte[LARGE - tracks.size()]));
                return joined(box("moov", tracks.toByteArray()));
            }
        },
        MANY_PLACES {
            @Override byte[] file() {
                int[] chunks = new int[VideoMetadata.MAX_BLANKS - 100];
                for (int i = 0; i < chunks.length; i++) {
                    chunks[i] = (i * 37) % LARGE;
                }
                return joined(box("moov", timed(chunks, Integer.MAX_VALUE)), box("mdat", new byte[LARGE]));
            }
        };

        static final int LARGE = 12 * 1024 * 1024;

        abstract byte[] file();
    }

    /** 위치를 시간에 따라 적은 트랙. 값 하나가 {@code size} 바이트이고 {@code chunks} 에 하나씩 있다. */
    private static byte[] timed(int[] chunks, int size) {
        ByteBuffer places = ByteBuffer.allocate(8 + chunks.length * 4).putInt(0).putInt(chunks.length);
        for (int chunk : chunks) {
            places.putInt(chunk);
        }
        byte[] tables = box("stbl", box("stsd", joined(new byte[] {0, 0, 0, 0, 0, 0, 0, 1}, box("camm", new byte[8]))),
                box("stsz", ByteBuffer.allocate(12).putInt(0).putInt(size).putInt(chunks.length).array()),
                box("stsc", ByteBuffer.allocate(20).putInt(0).putInt(1).putInt(1).putInt(1).putInt(1).array()),
                box("stco", places.array()));
        return box("trak", box("mdia", box("hdlr", joined(new byte[8], ascii("camm"), new byte[12])), box("minf", tables)));
    }

    private static VideoMetadata find(byte[] file) throws Unreadable {
        return VideoMetadata.find(file.length, new byte[0], (offset, length) -> Arrays.copyOfRange(
                file, (int) offset, (int) Math.min(file.length, offset + length)));
    }

    private static byte[] cleaned(byte[] original) throws Unreadable {
        byte[] file = original.clone();
        find(file).apply(file, 0);
        return file;
    }

    private static byte[] file(String name) throws IOException {
        try (var stream = VideoMetadataTest.class.getResourceAsStream("/video/" + name)) {
            return stream.readAllBytes();
        }
    }

    private static byte[] replaced(byte[] file, String from, String to) {
        return text(file).replace(from, to).getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] box(String type, byte[]... parts) {
        byte[] body = joined(parts);
        return ByteBuffer.allocate(8 + body.length).putInt(8 + body.length).put(ascii(type)).put(body).array();
    }

    private static byte[] joined(byte[]... parts) {
        var all = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            all.writeBytes(part);
        }
        return all.toByteArray();
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    /** 푼 그림과 소리의 지문. */
    private String frames(byte[] video) throws Exception {
        return run("ffmpeg", "-v", "error", "-i", save(video), "-map", "0:v", "-map", "0:a?", "-f", "framemd5", "-");
    }

    private String probe(byte[] video) throws Exception {
        return run("ffprobe", "-v", "error", "-select_streams", "v", "-show_entries",
                "stream=width,height,duration:stream_side_data=rotation", "-of", "default", save(video));
    }

    private String save(byte[] video) throws IOException {
        return Files.write(Files.createTempFile(directory, "video", ".mov"), video).toString();
    }

    private static String run(String... command) throws Exception {
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).isZero();
        return output;
    }

    private static boolean ffmpegAvailable() {
        try {
            return new ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0;
        } catch (IOException | InterruptedException missing) {
            return false;
        }
    }
}
