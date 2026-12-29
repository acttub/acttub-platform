package com.acttub.actingapi.integration.storage;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * 사진 파일에서 촬영 정보(위치·시각·기기·설명 글)를 지운다. 받는 형식({@link PhotoUploadType})인 JPEG·PNG·WebP·HEIC 를 파일
 * 앞부분으로 알아본다.
 *
 * <p>그림은 다시 압축하지 않고 정보 칸만 0 으로 덮는다. <b>파일 크기와 그림 자료의 자리가 그대로라</b> 두 번 돌려도 같은 결과이고,
 * 올린 크기를 확인하는 단계와 HEIC 안의 위치표를 고칠 필요가 없다. 돌아간 방향(EXIF orientation)만 새로 적어 남긴다 — 없애면
 * 사진이 누워 보인다. 색 정보(ICC)도 남긴다. 그림 뒤에 덧붙은 자료(움직이는 사진의 영상, 두 번째 그림)는 제 위치 정보를 따로
 * 가지므로 함께 덮는다.
 */
final class PhotoMetadata {

    /** 받는 네 형식으로 읽히지 않는다. */
    @SuppressWarnings("serial")
    static final class Unreadable extends Exception {
        Unreadable(String reason) {
            super(reason);
        }
    }

    private static final byte[] EXIF = ascii("Exif\0\0");
    private static final Set<String> PNG_KEPT = Set.of(
            "tRNS", "cHRM", "gAMA", "iCCP", "sBIT", "sRGB", "cICP", "mDCV", "cLLI", "bKGD", "hIST", "pHYs", "sPLT",
            "acTL", "fcTL", "fdAT");
    private static final Set<String> WEBP_KEPT = Set.of("VP8X", "VP8 ", "VP8L", "ALPH", "ANIM", "ANMF", "ICCP");

    private final byte[] file;
    private boolean changed;
    private long pixels;
    /**
     * HEIC 의 위치표를 따라가며 더 볼 수 있는 양. 표는 칸 수와 자리를 마음대로 적을 수 있어, 파일보다 많은 칸이나 같은 자리를 거듭
     * 가리키는 표에 오래 매이지 않게 파일 전체에서 한 번만 준다.
     */
    private long budget;

    private PhotoMetadata(byte[] file) {
        this.file = file;
        this.budget = file.length;
    }

    /** {@code photo} 를 그 자리에서 고치고, 고쳤는지({@link #changed()})와 그림의 크기({@link #pixels()})를 알려 준다. */
    static PhotoMetadata clean(byte[] photo) throws Unreadable {
        PhotoMetadata metadata = new PhotoMetadata(photo);
        try {
            if (metadata.at(0, new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})) {
                metadata.jpeg();
            } else if (metadata.at(0, new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'})) {
                metadata.png();
            } else if (metadata.at(0, ascii("RIFF")) && metadata.at(8, ascii("WEBP"))) {
                metadata.webp();
            } else if (metadata.at(4, ascii("ftyp"))) {
                metadata.heic();
            } else {
                throw new Unreadable("not a photo");
            }
        } catch (IndexOutOfBoundsException broken) {
            throw new Unreadable("broken structure");
        }
        return metadata;
    }

    /** 고친 것이 있는가. */
    boolean changed() {
        return changed;
    }

    /** 파일에 적힌 가로×세로. 여러 번 적혔으면 가장 큰 것이고, 적히지 않았으면 0 이다. */
    long pixels() {
        return pixels;
    }

    // ── JPEG ────────────────────────────────────────────────────────────────

    private void jpeg() throws Unreadable {
        boolean scanned = false;
        int position = 2;
        while (position < file.length) {
            if (u8(position) != 0xFF) {
                // 조각 사이에 낀 자투리. 그림을 읽는 쪽은 건너뛴다.
                blank(position, ++position);
                continue;
            }
            int marker = position + 1 < file.length ? u8(position + 1) : 0xD9;
            if (marker == 0xFF) {
                position++;
                continue;
            }
            position += 2;
            if (marker == 0xD9) {
                blank(Math.min(position, file.length), file.length);
                break;
            }
            if (marker == 0x01 || marker >= 0xD0 && marker <= 0xD7) {
                continue;
            }
            int end = position + (position + 1 < file.length ? u16(position) : 0);
            if (end < position + 2 || end > file.length) {
                if (!scanned) {
                    throw new Unreadable("broken segment");
                }
                // 그림 자료 뒤가 깨졌다. 그림은 보이므로 받되, 알아볼 수 없는 나머지는 남기지 않는다.
                blank(position, file.length);
                break;
            }
            int body = position + 2;
            if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                size(u16(body + 3), u16(body + 1));
            }
            if (marker == 0xE1 && at(body, EXIF)) {
                keepOrientation(body, body + EXIF.length, end);
            } else if (marker >= 0xE0 && marker <= 0xEF && !keptApp(marker, body) || marker == 0xFE) {
                blank(body, end);
            }
            position = end;
            if (marker == 0xDA) {
                scanned = true;
                position = endOfScan(end);
            }
        }
        if (!scanned) {
            throw new Unreadable("no image data");
        }
    }

    /** 그림을 읽는 데 쓰는 것 셋: 해상도(JFIF), 색(ICC), 색 변환(Adobe). */
    private boolean keptApp(int marker, int body) {
        return marker == 0xE0 && at(body, ascii("JFIF\0"))
                || marker == 0xE2 && at(body, ascii("ICC_PROFILE\0"))
                || marker == 0xEE && at(body, ascii("Adobe"));
    }

    /** 압축된 그림 자료를 지나 다음 표식의 자리. 자료 안의 0xFF 는 뒤에 0 이나 다시 시작 표식이 온다. */
    private int endOfScan(int from) {
        for (int i = from; i + 1 < file.length; i++) {
            if (file[i] == (byte) 0xFF) {
                int next = u8(i + 1);
                if (next != 0 && next != 0xFF && (next < 0xD0 || next > 0xD7)) {
                    return i;
                }
            }
        }
        return file.length;
    }

    // ── PNG ─────────────────────────────────────────────────────────────────

    private void png() throws Unreadable {
        boolean drawn = false;
        int position = 8;
        while (position < file.length) {
            long length = position + 8 <= file.length ? u32(position) : Long.MAX_VALUE;
            String type = position + 8 <= file.length ? text(position + 4) : "";
            int body = position + 8;
            if (length > file.length - body - 4L) {
                if (type.equals("IDAT") || type.equals("fdAT")) {
                    drawn = true;
                } else {
                    blank(position, file.length);
                }
                break;
            }
            int end = body + (int) length;
            if (type.equals("IHDR")) {
                size(u32(body), u32(body + 4));
            }
            if (type.equals("eXIf") && keepOrientation(body, body, end)) {
                seal(position + 4, end);
            } else if (Character.isLowerCase(type.charAt(0)) && !PNG_KEPT.contains(type)) {
                // 빈 글 조각은 규격에 어긋난다. 읽는 쪽이 건너뛰는 이름으로 바꾼다.
                put(position + 4, ascii("skIp"));
                blank(body, end);
                seal(position + 4, end);
            }
            drawn |= type.equals("IDAT");
            position = end + 4;
            if (type.equals("IEND")) {
                blank(position, file.length);
                break;
            }
        }
        if (!drawn) {
            throw new Unreadable("no image data");
        }
    }

    /** 조각의 이름과 내용으로 검사값을 다시 적는다. */
    private void seal(int from, int end) {
        CRC32 crc = new CRC32();
        crc.update(file, from, end - from);
        put(end, ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    // ── WebP ────────────────────────────────────────────────────────────────

    private void webp() throws Unreadable {
        boolean drawn = false;
        int position = 12;
        long stated = Integer.toUnsignedLong(little().getInt(4)) + 8;
        int stop = (int) Math.min(stated, file.length);
        while (position + 8 <= stop) {
            String type = text(position);
            long length = Integer.toUnsignedLong(little().getInt(position + 4));
            int body = position + 8;
            int end = (int) Math.min(body + length, stop);
            drawn |= type.equals("VP8 ") || type.equals("VP8L") || type.equals("ANMF");
            switch (type) {
                case "VP8X" -> size(1 + (little().getInt(body + 4) & 0xFFFFFF), 1 + (little().getInt(body + 6) >>> 8));
                case "VP8 " -> size(little().getShort(body + 6) & 0x3FFF, little().getShort(body + 8) & 0x3FFF);
                case "VP8L" -> size(1 + (little().getInt(body + 1) & 0x3FFF), 1 + (little().getInt(body + 1) >>> 14 & 0x3FFF));
                default -> { }
            }
            if (type.equals("EXIF")) {
                int tiff = at(body, EXIF) ? body + EXIF.length : body;
                keepOrientation(body, tiff, end);
            } else if (!WEBP_KEPT.contains(type)) {
                blank(body, end);
            }
            position = (int) Math.min(body + length + (length & 1), stop);
        }
        blank(position, file.length);
        if (!drawn) {
            throw new Unreadable("no image data");
        }
    }

    // ── HEIC ────────────────────────────────────────────────────────────────

    private void heic() throws Unreadable {
        boolean image = false;
        for (Box box = box(0, file.length); box != null; box = box(box.end, file.length)) {
            switch (box.type) {
                case "ftyp", "mdat" -> { }
                case "meta" -> {
                    image = true;
                    items(box);
                }
                // 움직이는 사진의 영상, 따로 적은 설명. 읽는 쪽이 건너뛰는 빈 상자로 바꾼다.
                default -> {
                    put(box.start + 4, ascii("free"));
                    blank(box.body, box.end);
                }
            }
        }
        if (!image) {
            throw new Unreadable("no image data");
        }
    }

    /** 촬영 정보는 그림과 같은 자료 상자에 들어 있고, 자리는 {@code iloc} 표가 안다. */
    private void items(Box meta) throws Unreadable {
        Box names = null;
        Box places = null;
        Box inline = null;
        for (Box box = box(meta.body + 4, meta.end); box != null; box = box(box.end, meta.end)) {
            switch (box.type) {
                case "iinf" -> names = box;
                case "iloc" -> places = box;
                case "idat" -> inline = box;
                case "iprp" -> sizes(box);
                default -> { }
            }
        }
        if (names == null || places == null) {
            throw new Unreadable("no item table");
        }
        Set<Long> exif = new HashSet<>();
        Set<Long> texts = new HashSet<>();
        int first = names.body + (u8(names.body) == 0 ? 6 : 8);
        for (Box entry = box(first, names.end); entry != null; entry = box(entry.end, names.end)) {
            int version = u8(entry.body);
            if (version < 2) {
                throw new Unreadable("old item entry");
            }
            int idBytes = version == 2 ? 2 : 4;
            long id = number(entry.body + 4, idBytes);
            switch (text(entry.body + 4 + idBytes + 2)) {
                case "Exif" -> exif.add(id);
                case "mime", "uri " -> texts.add(id);
                default -> { }
            }
        }
        if (!exif.isEmpty() || !texts.isEmpty()) {
            places(places, inline, exif, texts);
        }
    }

    /** 사진과 그 조각, 작은 그림의 크기가 저마다 {@code ispe} 상자에 있다. */
    private void sizes(Box properties) throws Unreadable {
        for (Box list = box(properties.body, properties.end); list != null; list = box(list.end, properties.end)) {
            if (!list.type.equals("ipco")) {
                continue;
            }
            for (Box box = box(list.body, list.end); box != null; box = box(box.end, list.end)) {
                if (box.type.equals("ispe")) {
                    size(u32(box.body + 4), u32(box.body + 8));
                }
            }
        }
    }

    private void places(Box table, Box inline, Set<Long> exif, Set<Long> texts) throws Unreadable {
        int version = u8(table.body);
        int offsetBytes = u8(table.body + 4) >> 4;
        int lengthBytes = u8(table.body + 4) & 15;
        int baseBytes = u8(table.body + 5) >> 4;
        int indexBytes = version == 0 ? 0 : u8(table.body + 5) & 15;
        int idBytes = version < 2 ? 2 : 4;
        long count = number(table.body + 6, idBytes);
        int position = table.body + 6 + idBytes;
        for (long i = 0; i < count; i++) {
            long id = number(position, idBytes);
            position += idBytes;
            int method = version == 0 ? 0 : u16(position) & 15;
            position += (version == 0 ? 0 : 2) + 2;
            long base = number(position, baseBytes);
            position += baseBytes;
            int extents = u16(position);
            position += 2;
            boolean target = exif.contains(id) || texts.contains(id);
            if (target && (method > 1 || method == 1 && inline == null || exif.contains(id) && extents != 1)) {
                throw new Unreadable("unsupported item place");
            }
            for (int extent = 0; extent < extents; extent++) {
                long offset = base + number(position + indexBytes, offsetBytes) + (method == 1 && target ? inline.body : 0);
                long length = number(position + indexBytes + offsetBytes, lengthBytes);
                position += indexBytes + offsetBytes + lengthBytes;
                spend(1);
                if (!target) {
                    continue;
                }
                if (offset < 0 || length < 0 || offset > file.length || length > file.length - offset) {
                    throw new Unreadable("item outside the file");
                }
                spend(length);
                int from = (int) offset;
                int end = (int) (offset + length);
                if (exif.contains(id) && length > 4) {
                    long header = u32(from);
                    if (header <= length - 4) {
                        keepOrientation(from, from + 4 + (int) header, end);
                        continue;
                    }
                }
                blank(from, end);
            }
        }
        if (position > table.end) {
            throw new Unreadable("broken item table");
        }
    }

    private void spend(long amount) throws Unreadable {
        budget -= amount;
        if (budget < 0) {
            throw new Unreadable("item table larger than the file");
        }
    }

    private record Box(int start, String type, int body, int end) {
    }

    private Box box(int start, int limit) throws Unreadable {
        if (start == limit) {
            return null;
        }
        if (start + 8 > limit) {
            throw new Unreadable("broken box");
        }
        long size = u32(start);
        int body = start + 8;
        if (size == 1) {
            size = number(body, 8);
            body += 8;
        } else if (size == 0) {
            size = limit - start;
        }
        if (size < body - start || size > limit - start) {
            throw new Unreadable("broken box");
        }
        return new Box(start, text(start + 4), body, start + (int) size);
    }

    // ── 공통 ────────────────────────────────────────────────────────────────

    /**
     * EXIF 칸 하나를 방향 값만 든 EXIF 로 바꾼다. 방향이 없으면 통째로 비운다. {@code from} 과 {@code tiff} 사이의 머리말은 방향을
     * 남길 때 그대로 둔다.
     */
    private boolean keepOrientation(int from, int tiff, int end) {
        int orientation = orientation(tiff, end);
        if (orientation == 0) {
            blank(from, end);
            return false;
        }
        byte[] kept = ByteBuffer.allocate(26).put(ascii("MM\0*")).putInt(8).putShort((short) 1)
                .putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0)
                .putInt(0).array();
        put(tiff, kept);
        blank(tiff + kept.length, end);
        return true;
    }

    /** 1~8. 없거나 읽을 수 없으면 0. */
    private int orientation(int tiff, int end) {
        if (end - tiff < 26) {
            return 0;
        }
        ByteBuffer exif = ByteBuffer.wrap(file, tiff, end - tiff).slice()
                .order(file[tiff] == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        long directory = Integer.toUnsignedLong(exif.getInt(4));
        if (exif.getShort(2) != 42 || directory + 2 > exif.limit()) {
            return 0;
        }
        int entries = Short.toUnsignedInt(exif.getShort((int) directory));
        for (long entry = directory + 2; entries-- > 0 && entry + 12 <= exif.limit(); entry += 12) {
            if (exif.getShort((int) entry) == 0x0112) {
                int value = exif.getShort((int) entry + 8);
                return value >= 1 && value <= 8 ? value : 0;
            }
        }
        return 0;
    }

    private void size(long width, long height) {
        long area = height != 0 && width > Long.MAX_VALUE / height ? Long.MAX_VALUE : width * height;
        pixels = Math.max(pixels, area);
    }

    private void blank(int from, int end) {
        for (int i = from; i < end; i++) {
            changed |= file[i] != 0;
            file[i] = 0;
        }
    }

    private void put(int from, byte[] value) {
        changed |= !Arrays.equals(file, from, from + value.length, value, 0, value.length);
        System.arraycopy(value, 0, file, from, value.length);
    }

    private boolean at(int from, byte[] value) {
        return from + value.length <= file.length
                && Arrays.equals(file, from, from + value.length, value, 0, value.length);
    }

    private ByteBuffer little() {
        return ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
    }

    private int u8(int from) {
        return file[from] & 0xFF;
    }

    private int u16(int from) {
        return (int) number(from, 2);
    }

    private long u32(int from) {
        return number(from, 4);
    }

    private long number(int from, int bytes) {
        long value = 0;
        for (int i = 0; i < bytes; i++) {
            value = value << 8 | u8(from + i);
        }
        return value;
    }

    private String text(int from) {
        return new String(file, from, 4, StandardCharsets.ISO_8859_1);
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.ISO_8859_1);
    }
}
