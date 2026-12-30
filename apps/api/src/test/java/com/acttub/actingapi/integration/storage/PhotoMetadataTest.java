package com.acttub.actingapi.integration.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Random;
import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 재료({@code src/test/resources/photo})는 같은 그림 96×64 를 네 형식으로 담은 것이다. 지어낸 위치(12.345678, 98.765432)·기기(FakeMake)·
 * 시각·도시(FakeCity)가 적혀 있고, 돌아간 방향은 6이다.
 */
class PhotoMetadataTest {
    /** 방향 6만 든 EXIF. */
    private static final byte[] ORIENTATION_ONLY = {
        'M', 'M', 0, '*', 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0
    };

    @ParameterizedTest
    @ValueSource(strings = {"jpg", "png", "webp", "heic"})
    void onlyTheOrientationIsLeft(String format) throws Exception {
        byte[] original = photo(format);
        assertThat(text(original)).contains("FakeMake").contains("2001:02:03");

        byte[] cleaned = original.clone();
        assertThat(PhotoMetadata.clean(cleaned).changed()).isTrue();

        assertThat(cleaned).as("올린 크기를 다시 견줘도 같다").hasSameSizeAs(original);
        assertThat(text(cleaned)).doesNotContain("FakeMake", "FakeModel", "FakeCity", "2001:02:03", "xmpmeta");
        assertThat(count(cleaned, ORIENTATION_ONLY)).isEqualTo(1);
        assertThat(PhotoMetadata.clean(cleaned).changed()).as("다시 돌리면 고칠 것이 없다").isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"jpg", "png", "webp", "heic"})
    void theSizeOfThePictureIsRead(String format) throws Exception {
        assertThat(PhotoMetadata.clean(photo(format)).pixels()).isEqualTo(96L * 64);
    }

    @ParameterizedTest
    @ValueSource(strings = {"jpg", "png"})
    void thePictureStaysTheSame(String format) throws Exception {
        byte[] cleaned = photo(format);
        PhotoMetadata.clean(cleaned);

        assertThat(pixels(cleaned)).isEqualTo(pixels(photo(format)));
        assertThat(text(cleaned)).as("색 정보는 남는다").contains("png".equals(format) ? "iCCP" : "ICC_PROFILE");
    }

    /** 자바에는 이 두 형식을 푸는 도구가 없다. 그림 자료가 한 바이트도 바뀌지 않은 것을 본다. */
    @Test
    void thePictureDataOfTheOtherTwoIsUntouched() throws Exception {
        byte[] webp = photo("webp");
        byte[] cleanedWebp = webp.clone();
        PhotoMetadata.clean(cleanedWebp);
        int exif = text(webp).indexOf("EXIF");
        assertThat(Arrays.copyOf(cleanedWebp, exif)).isEqualTo(Arrays.copyOf(webp, exif));

        byte[] heic = photo("heic");
        byte[] cleanedHeic = heic.clone();
        PhotoMetadata.clean(cleanedHeic);
        // 이 파일의 자료 상자는 EXIF, XMP, 그림 순서다.
        int from = text(heic).indexOf("mdat") + 4;
        int end = text(heic).indexOf("</x:xmpmeta>") + "</x:xmpmeta>".length();
        for (int i = 0; i < heic.length; i++) {
            if (heic[i] != cleanedHeic[i]) {
                assertThat(i).as("바뀐 자리는 촬영 정보 칸 안이다").isBetween(from, end);
            }
        }
    }

    @Test
    void whatIsAppendedAfterThePictureIsErased() throws Exception {
        for (String format : new String[] {"jpg", "png"}) {
            byte[] photo = photo(format);
            byte[] moving = Arrays.copyOf(photo, photo.length + 64);
            byte[] appended = ascii("....ftypmp42....udta+12.3456+098.7654/");
            System.arraycopy(appended, 0, moving, photo.length, appended.length);

            assertThat(PhotoMetadata.clean(moving).changed()).isTrue();
            assertThat(text(moving)).as(format).doesNotContain("+12.3456");
            assertThat(pixels(moving)).isEqualTo(pixels(photo));
        }
    }

    @Test
    void aCutPictureIsStillAPictureButANonPictureIsNot() throws Exception {
        byte[] photo = photo("jpg");
        byte[] cut = Arrays.copyOf(photo, photo.length - 40);
        assertThat(PhotoMetadata.clean(cut).changed()).isTrue();
        assertThat(text(cut)).doesNotContain("FakeMake");

        for (byte[] broken : new byte[][] {
            {}, ascii("hello"), Arrays.copyOf(photo, 30), Arrays.copyOf(photo("heic"), 60),
            ascii("\0\0\0\u0010ftypisom\0\0\0\0\0\0\0\u0008moov"), ascii("RIFF\u0004\0\0\0WEBP"),
            ascii("\u0089PNG\r\n\u001a\n")
        }) {
            assertThatThrownBy(() -> PhotoMetadata.clean(broken.clone())).isInstanceOf(PhotoMetadata.Unreadable.class);
        }
    }

    /** 바이트를 아무렇게나 바꿔도 끝나고, 읽을 수 없다는 것 말고 다른 예외가 새지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"jpg", "png", "webp", "heic"})
    void brokenBytesNeverEscapeAsAnotherFailure(String format) throws Exception {
        byte[] photo = photo(format);
        Random random = new Random(7);
        for (int round = 0; round < 3_000; round++) {
            byte[] broken = photo.clone();
            for (int i = 0; i < 1 + round % 4; i++) {
                broken[random.nextInt(round % 2 == 0 ? Math.min(600, broken.length) : broken.length)] = (byte) random.nextInt(256);
            }
            Throwable failure = catchThrowable(() -> PhotoMetadata.clean(broken));
            assertThat(failure == null || failure instanceof PhotoMetadata.Unreadable).as("%s", failure).isTrue();
        }
    }

    /** 받는 가장 큰 크기로 가장 오래 걸리는 모양을 만든다. 고칠 수 있든 없든 곧 끝나야 다른 회원의 사진이 기다리지 않는다. */
    @ParameterizedTest
    @EnumSource
    void theWorstFileOfTheLargestSizeEndsWithinASecond(Worst worst) throws Exception {
        byte[] file = worst.file();
        assertThat(file).hasSizeBetween((int) PhotoUploadType.MAX_BYTES * 9 / 10, (int) PhotoUploadType.MAX_BYTES);

        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> catchThrowable(() -> PhotoMetadata.clean(file)));
    }

    private enum Worst {
        JPEG_SMALLEST_SEGMENTS {
            @Override
            byte[] file() {
                return filled(ascii("\u00FF\u00D8"), ascii("\u00FF\u00E1\0\u0002"));
            }
        },
        JPEG_NO_SEGMENTS {
            @Override
            byte[] file() {
                return filled(ascii("\u00FF\u00D8\u00FF\u00E1\0\u0002"), ascii("x"));
            }
        },
        PNG_SMALLEST_CHUNKS {
            @Override
            byte[] file() {
                return filled(ascii("\u0089PNG\r\n\u001a\n"), ascii("\0\0\0\0tEXt\0\0\0\0"));
            }
        },
        WEBP_SMALLEST_CHUNKS {
            @Override
            byte[] file() {
                return filled(ascii("RIFF\u00FF\u00FF\u00FF\u007FWEBP"), ascii("XMP \0\0\0\0"));
            }
        },
        HEIC_SMALLEST_BOXES {
            @Override
            byte[] file() {
                return filled(box("ftyp", ascii("heic\0\0\0\0")), ascii("\0\0\0\u0008free"));
            }
        },
        /** 자리를 차지하지 않는 칸을 항목마다 가장 많이 적은 위치표. */
        HEIC_EMPTY_EXTENTS {
            @Override
            byte[] file() {
                int items = (int) PhotoUploadType.MAX_BYTES / 10 - 100;
                byte[] item = ascii("\0\0\0\u0001\0\0\0\0\u00FF\u00FF");
                ByteBuffer table = ByteBuffer.allocate(10 + items * item.length).putInt(2 << 24).putShort((short) 0).putInt(items);
                while (table.hasRemaining()) {
                    table.put(item);
                }
                return join(box("ftyp", ascii("heic\0\0\0\0")), box("meta", join(new byte[4], TEXT_ITEM, box("iloc", table.array()))));
            }
        },
        /** 저마다 파일의 절반을 가리키는 위치표 여럿. */
        HEIC_OVERLAPPING_TABLES {
            @Override
            byte[] file() {
                int half = (int) PhotoUploadType.MAX_BYTES / 2;
                byte[] place = ByteBuffer.allocate(24).putInt(0).put((byte) 0x44).put((byte) 0).putShort((short) 1)
                        .putShort((short) 0xFFFF).putShort((short) 0).putShort((short) 1).putInt(0).putInt(half).array();
                byte[] meta = box("meta", join(new byte[4], TEXT_ITEM, box("iloc", place)));
                return filled(join(box("ftyp", ascii("heic\0\0\0\0")), box("mdat", new byte[half])), meta);
            }
        };

        /** 글 항목 하나(번호 0xFFFF)를 적은 이름표. */
        private static final byte[] TEXT_ITEM = box("iinf",
                join(ascii("\0\0\0\0\0\u0001"), box("infe", ascii("\u0002\0\0\0\u00FF\u00FF\0\0mime\0"))));

        abstract byte[] file();

        private static byte[] filled(byte[] head, byte[] part) {
            ByteBuffer file = ByteBuffer.allocate(
                    head.length + ((int) PhotoUploadType.MAX_BYTES - head.length) / part.length * part.length).put(head);
            while (file.hasRemaining()) {
                file.put(part);
            }
            return file.array();
        }

        private static byte[] box(String type, byte[] body) {
            return ByteBuffer.allocate(body.length + 8).putInt(body.length + 8).put(ascii(type)).put(body).array();
        }

        private static byte[] join(byte[]... parts) {
            var out = new ByteArrayOutputStream();
            for (byte[] part : parts) {
                out.writeBytes(part);
            }
            return out.toByteArray();
        }
    }

    private static byte[] photo(String format) throws IOException {
        try (var file = PhotoMetadataTest.class.getResourceAsStream("/photo/photo." + format)) {
            return file.readAllBytes();
        }
    }

    private static byte[] pixels(byte[] photo) throws IOException {
        var image = ImageIO.read(new ByteArrayInputStream(photo));
        var out = new ByteArrayOutputStream();
        for (int rgb : image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth())) {
            out.write(rgb >> 16);
            out.write(rgb >> 8);
            out.write(rgb);
        }
        return out.toByteArray();
    }

    private static int count(byte[] file, byte[] part) {
        int found = 0;
        for (int i = 0; i + part.length <= file.length; i++) {
            found += Arrays.equals(file, i, i + part.length, part, 0, part.length) ? 1 : 0;
        }
        return found;
    }

    private static String text(byte[] file) {
        return new String(file, StandardCharsets.ISO_8859_1);
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.ISO_8859_1);
    }
}
