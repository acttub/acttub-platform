package com.acttub.actingapi.integration.storage;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 영상 파일(MP4·MOV)에서 촬영 정보(위치·기기·설명 글)가 적힌 자리를 찾는다. 두 형식은 크기와 이름이 앞에 붙은 상자가 이어지고
 * 겹치는 같은 짜임이다.
 *
 * <p>그림과 소리는 풀지도 다시 압축하지도 않는다. 정보가 든 상자의 이름을 「빈 자리」({@code free})로 바꾸고 속을 0 으로 덮으므로
 * <b>파일 크기와 나머지 자료의 자리가 그대로</b>이고, 큰 영상도 고친 조각만 다시 올리면 된다. 재생에 쓰는 상자만 남기고 나머지는 모르는
 * 것까지 지운다. 그림·소리가 아닌 트랙(시간에 따라 적은 위치, 자막)도 지운다. 돌아간 방향은 트랙 머리에 있어 남는다.
 */
final class VideoMetadata implements ObjectStorage.Edit {

    /** 영상으로 읽히지 않아 무엇이 적혔는지 알 수 없다. */
    @SuppressWarnings("serial")
    static final class Unreadable extends Exception {
        Unreadable(String reason) {
            super(reason);
        }
    }

    /** 파일의 {@code offset} 부터 {@code length} 바이트를 읽는다. */
    interface Reader {
        byte[] read(long offset, int length);
    }

    /** 한 번에 읽는 양. 짧은 영상의 목차({@code moov})가 한 번에 들어온다. */
    static final int WINDOW = 1024 * 1024;
    /**
     * 상자를 찾아가며 읽는 횟수의 상한. 폰이 만든 영상은 두세 번이면 끝난다. 그림 자료를 여러 조각으로 나눠 적은 영상은 조각마다
     * 한 번씩 읽을 수 있어 파일 크기만큼 더 허락한다.
     */
    static final int MAX_READS = 32;
    /** 목차의 상한. 5분짜리 영상도 2MB 가 되지 않는다. */
    static final int MAX_INDEX_BYTES = 16 * 1024 * 1024;
    /** 목차 안 상자 수의 상한. 폰이 만든 영상은 이백 개가 되지 않는다. */
    static final int MAX_BOXES = 10_000;
    /** 지울 자리의 상한. */
    static final int MAX_BLANKS = 100_000;

    private static final Set<String> FILE_KEPT = Set.of(
            "ftyp", "styp", "sidx", "ssix", "moov", "moof", "mfra", "mdat", "pdin", "free", "skip", "wide");
    private static final Set<String> MOVIE_KEPT = Set.of("mvhd", "trak", "mvex", "iods", "free", "skip", "wide");
    private static final Set<String> TRACK_KEPT = Set.of(
            "tkhd", "edts", "mdia", "tref", "tapt", "clip", "matt", "load", "free", "skip", "wide");
    private static final Set<String> MEDIA_KEPT = Set.of("mdhd", "hdlr", "minf", "elng", "free", "skip", "wide");
    /** 그림, 소리, 시간 코드. */
    private static final Set<String> TRACKS_KEPT = Set.of("vide", "soun", "tmcd");
    private static final byte[] FREE = ascii("free");
    private static final byte[] LOCATION = ascii("location");

    private final long size;
    private final Reader reader;
    private byte[] window;
    private long windowStart;
    private int reads;
    private long indexBytes;
    private int boxes;
    private boolean fragmented;

    /** 0 으로 덮을 자리. 다 찾은 뒤에는 앞에서부터 놓이고 겹치지 않는다. */
    private List<Range> blanks = new ArrayList<>();
    /** 이름을 {@code free} 로 바꿀 자리. */
    private final List<Long> renames = new ArrayList<>();
    /** 찍은 시각. 다른 지울 것이 있을 때만 함께 지운다. */
    private final List<Range> times = new ArrayList<>();

    private record Range(long from, long to) {
    }

    /** 상자 하나. {@code body} 부터 {@code end} 앞까지가 속이다. */
    private record Box(String type, long start, long body, long end) {
    }

    private VideoMetadata(long size, byte[] start, Reader reader) {
        this.size = size;
        this.window = start;
        this.reader = reader;
    }

    /**
     * @param start 이미 읽은 앞부분. 없으면 빈 배열이다
     * @return 지울 곳. 없으면 {@link #isEmpty()} 다
     */
    static VideoMetadata find(long size, byte[] start, Reader reader) throws Unreadable {
        VideoMetadata found = new VideoMetadata(size, start, reader);
        try {
            found.file();
        } catch (IndexOutOfBoundsException | NegativeArraySizeException broken) {
            throw new Unreadable("broken structure");
        }
        found.window = null;
        if (!found.isEmpty()) {
            found.blanks.addAll(found.times);
            found.blanks = merged(found.blanks);
        }
        return found;
    }

    boolean isEmpty() {
        return blanks.isEmpty() && renames.isEmpty();
    }

    @Override
    public boolean touches(long from, long to) {
        return blanks.stream().anyMatch(blank -> blank.from < to && from < blank.to)
                || renames.stream().anyMatch(name -> name < to && from < name + FREE.length);
    }

    @Override
    public void apply(byte[] bytes, long from) {
        long to = from + bytes.length;
        for (Range blank : blanks) {
            if (blank.from < to && from < blank.to) {
                Arrays.fill(bytes, (int) (Math.max(blank.from, from) - from), (int) (Math.min(blank.to, to) - from), (byte) 0);
            }
        }
        for (long name : renames) {
            for (int i = 0; i < FREE.length; i++) {
                if (name + i >= from && name + i < to) {
                    bytes[(int) (name + i - from)] = FREE[i];
                }
            }
        }
    }

    // ── 상자 ────────────────────────────────────────────────────────────────

    private void file() throws Unreadable {
        boolean indexed = false;
        for (long position = 0; position < size;) {
            if (size - position < 8) {
                blank(position, size);
                break;
            }
            byte[] head = peek(position);
            long length = u32(head, 0);
            String type = type(head, 4);
            int header = 8;
            if (length == 1) {
                length = i64(head, 8);
                header = 16;
            } else if (length == 0) {
                length = size - position;
            }
            // 그림 자료가 끊긴 파일은 앞부분이 재생된다. 다른 상자가 파일 밖으로 나가면 무엇인지 알 수 없다.
            if (type.equals("mdat") && length > size - position) {
                length = size - position;
            }
            if (length < header || length > size - position) {
                throw new Unreadable("broken box");
            }
            Box box = new Box(type, position, position + header, position + length);
            if (type.equals("moov")) {
                index(box);
                indexed = true;
            } else if (!FILE_KEPT.contains(type)) {
                blank(box);
            }
            position = box.end;
        }
        if (!indexed) {
            throw new Unreadable("no index");
        }
    }

    /** 목차 상자. 작아서 통째로 읽는다. */
    private void index(Box moov) throws Unreadable {
        indexBytes += moov.end - moov.start;
        if (indexBytes > MAX_INDEX_BYTES) {
            throw new Unreadable("index is too large");
        }
        int length = (int) (moov.end - moov.start);
        byte[] bytes = moov.start >= windowStart && moov.end <= windowStart + window.length
                ? Arrays.copyOfRange(window, (int) (moov.start - windowStart), (int) (moov.end - windowStart))
                : reader.read(moov.start, length);
        if (bytes.length < length) {
            throw new Unreadable("short read");
        }
        Index index = new Index(bytes, moov.start);
        List<Box> children = index.children(moov);
        fragmented |= children.stream().anyMatch(child -> child.type.equals("mvex"));
        for (Box child : children) {
            if (child.type.equals("cmov")) {
                throw new Unreadable("compressed index");
            } else if (!MOVIE_KEPT.contains(child.type)) {
                blank(child);
            } else if (child.type.equals("mvhd")) {
                index.times(child);
            } else if (child.type.equals("trak")) {
                track(index, child);
            }
        }
    }

    private void track(Index index, Box trak) throws Unreadable {
        List<Box> children = index.children(trak);
        Box media = only(children, "mdia");
        List<Box> parts = index.children(media);
        if (!TRACKS_KEPT.contains(index.type(only(parts, "hdlr").body + 8))) {
            samples(index, media);
            blank(trak);
            return;
        }
        for (Box child : children) {
            if (!TRACK_KEPT.contains(child.type)) {
                blank(child);
            } else if (child.type.equals("tkhd")) {
                index.times(child);
            }
        }
        for (Box part : parts) {
            if (!MEDIA_KEPT.contains(part.type)) {
                blank(part);
            } else if (part.type.equals("mdhd")) {
                index.times(part);
            }
        }
    }

    /**
     * 지우는 트랙이 그림 자료 사이에 흩어 둔 값을 덮는다. 폰이 늘 함께 적는 트랙(화면 방향, 찾은 얼굴)은 이름표에 위치가 없으면 값을 둔다 —
     * 트랙을 지우면 읽을 길이 없고, 덮으려면 파일 전체를 다시 올려야 한다.
     */
    private void samples(Index index, Box media) throws Unreadable {
        List<Box> tables = index.children(only(index.children(only(index.children(media), "minf")), "stbl"));
        Box formats = only(tables, "stsd");
        if (index.u32(formats.body + 4) == 0
                || index.type(formats.body + 12).equals("mebx") && !index.contains(formats, LOCATION)) {
            return;
        }
        if (fragmented) {
            throw new Unreadable("samples are in fragments");
        }
        Box sizes = only(tables, "stsz");
        Box groups = only(tables, "stsc");
        Box wide = find(tables, "co64");
        Box chunks = wide == null ? only(tables, "stco") : wide;
        long same = index.u32(sizes.body + 4);
        long sampleCount = index.rows(sizes, sizes.body + 8, same == 0 ? 4 : 0);
        long groupCount = index.rows(groups, groups.body + 4, 12);
        long chunkCount = index.rows(chunks, chunks.body + 4, wide == null ? 4 : 8);
        long sample = 0;
        long group = 0;
        for (long chunk = 0; chunk < chunkCount && groupCount > 0; chunk++) {
            while (group + 1 < groupCount && index.u32(groups.body + 8 + (group + 1) * 12) <= chunk + 1) {
                group++;
            }
            long count = index.u32(groups.body + 8 + group * 12 + 4);
            long length = same > 0 && count > size / same ? size : same * count;
            for (long i = 0; same == 0 && i < count && sample < sampleCount; i++, sample++) {
                length += index.u32(sizes.body + 12 + sample * 4);
            }
            long from = wide == null ? index.u32(chunks.body + 8 + chunk * 4) : index.i64(chunks.body + 8 + chunk * 8);
            if (from < 0 || from > size) {
                throw new Unreadable("sample outside the file");
            }
            blank(from, Math.min(size, from + length));
        }
    }

    private void blank(Box box) throws Unreadable {
        if (box.type.equals("free") || box.body == box.end) {
            return;
        }
        renames.add(box.start + 4);
        blank(box.body, box.end);
    }

    private void blank(long from, long to) throws Unreadable {
        if (from < to) {
            blanks.add(new Range(from, to));
        }
        if (blanks.size() > MAX_BLANKS) {
            throw new Unreadable("too many places");
        }
    }

    private static Box only(List<Box> boxes, String type) throws Unreadable {
        Box found = find(boxes, type);
        if (found == null) {
            throw new Unreadable("no " + type);
        }
        return found;
    }

    private static Box find(List<Box> boxes, String type) {
        return boxes.stream().filter(box -> box.type.equals(type)).findFirst().orElse(null);
    }

    private static List<Range> merged(List<Range> ranges) {
        List<Range> merged = new ArrayList<>();
        for (Range range : ranges.stream().sorted(Comparator.comparingLong(Range::from)).toList()) {
            Range last = merged.isEmpty() ? null : merged.getLast();
            if (last != null && range.from <= last.to) {
                merged.set(merged.size() - 1, new Range(last.from, Math.max(last.to, range.to)));
            } else {
                merged.add(range);
            }
        }
        return merged;
    }

    /** 상자 머리 16 바이트. 읽은 창 안에 있으면 다시 읽지 않는다. */
    private byte[] peek(long position) throws Unreadable {
        int need = (int) Math.min(16, size - position);
        if (position < windowStart || position + need > windowStart + window.length) {
            if (++reads > MAX_READS + size / WINDOW) {
                throw new Unreadable("too many boxes");
            }
            window = reader.read(position, (int) Math.min(WINDOW, size - position));
            windowStart = position;
        }
        int at = (int) (position - windowStart);
        if (window.length - at < 8) {
            throw new Unreadable("short read");
        }
        return Arrays.copyOfRange(window, at, at + 16);
    }

    /** 통째로 읽은 목차. 자리는 모두 파일의 처음부터 센다. */
    private final class Index {
        private final byte[] bytes;
        private final long start;

        Index(byte[] bytes, long start) {
            this.bytes = bytes;
            this.start = start;
        }

        List<Box> children(Box parent) throws Unreadable {
            List<Box> children = new ArrayList<>();
            // 8 바이트가 되지 않는 나머지는 옛 QuickTime 의 끝 표시다.
            for (long position = parent.body; parent.end - position >= 8;) {
                long length = u32(position);
                int header = 8;
                if (length == 1) {
                    length = i64(position + 8);
                    header = 16;
                } else if (length == 0) {
                    length = parent.end - position;
                }
                if (length < header || length > parent.end - position) {
                    throw new Unreadable("broken box");
                }
                if (++boxes > MAX_BOXES) {
                    throw new Unreadable("too many boxes");
                }
                children.add(new Box(type(position + 4), position, position + header, position + length));
                position += length;
            }
            return children;
        }

        /** {@code at} 에 적힌 표의 줄 수. 한 줄이 {@code width} 바이트인 표가 상자 밖으로 나가면 깨진 파일이다. */
        long rows(Box table, long at, int width) throws Unreadable {
            long count = u32(at);
            if (at + 4 + count * width > table.end) {
                throw new Unreadable("broken table");
            }
            return count;
        }

        /** 상자의 만든 시각과 고친 시각. */
        void times(Box box) {
            int width = bytes[at(box.body)] == 1 ? 16 : 8;
            for (long i = box.body + 4; i < box.body + 4 + width; i++) {
                if (bytes[at(i)] != 0) {
                    times.add(new Range(box.body + 4, box.body + 4 + width));
                    return;
                }
            }
        }

        boolean contains(Box box, byte[] word) {
            for (int i = at(box.body); i + word.length <= at(box.end); i++) {
                if (Arrays.equals(bytes, i, i + word.length, word, 0, word.length)) {
                    return true;
                }
            }
            return false;
        }

        String type(long position) {
            return VideoMetadata.type(bytes, at(position));
        }

        long u32(long position) {
            return VideoMetadata.u32(bytes, at(position));
        }

        long i64(long position) {
            return VideoMetadata.i64(bytes, at(position));
        }

        private int at(long position) {
            return Math.toIntExact(Math.min(Integer.MAX_VALUE, position - start));
        }
    }

    private static long u32(byte[] bytes, int at) {
        return (bytes[at] & 0xFFL) << 24 | (bytes[at + 1] & 0xFF) << 16 | (bytes[at + 2] & 0xFF) << 8 | bytes[at + 3] & 0xFF;
    }

    private static long i64(byte[] bytes, int at) {
        return u32(bytes, at) << 32 | u32(bytes, at + 4);
    }

    private static String type(byte[] bytes, int at) {
        return new String(bytes, at, 4, StandardCharsets.ISO_8859_1);
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }
}
