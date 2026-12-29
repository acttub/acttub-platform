package com.acttub.actingapi.reading.reading.app;

import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

/**
 * m4a(MP4) 파일에 적힌 소리의 길이. 녹음을 올릴 때마다 부르므로 프로세스를 띄우지 않고 목차({@code moov})의 머리만 읽는다.
 * 파일은 크기와 이름이 앞에 붙은 상자가 이어지고 겹치는 짜임이다.
 */
final class M4aLength {
    private static final int MOOV = 0x6d6f6f76;
    private static final int MVHD = 0x6d766864;
    /** 있으면 소리가 조각으로 나뉘어 있어 목차의 길이가 전체가 아니다. */
    private static final int MVEX = 0x6d766578;
    /** 상자를 찾아가는 횟수의 상한. 폰이 만든 파일은 열 개를 넘지 않는다. */
    private static final int MAX_BOXES = 1_000;

    private M4aLength() {
    }

    /** @return MP4 가 아니거나, 끊겼거나, 길이가 적혀 있지 않으면 빈 값 */
    static Optional<Duration> read(Path file) throws IOException {
        try (RandomAccessFile source = new RandomAccessFile(file.toFile(), "r")) {
            long end = enter(source, MOOV, source.length());
            long index = source.getFilePointer();
            if (end < 0 || enter(source, MVEX, end) >= 0) {
                return Optional.empty();
            }
            source.seek(index);
            if (enter(source, MVHD, end) < 0) {
                return Optional.empty();
            }
            boolean wide = source.readInt() >>> 24 == 1;
            // 만든 시각과 고친 시각.
            source.seek(source.getFilePointer() + (wide ? 16 : 8));
            long perSecond = Integer.toUnsignedLong(source.readInt());
            long length = wide ? source.readLong() : source.readInt();
            // 모두 1 이면 모른다는 뜻이다. 넓은 자리는 부호가 음수로 읽힌다.
            if (perSecond == 0 || length == 0 || length == -1 || wide && length < 0) {
                return Optional.empty();
            }
            length = wide ? length : Integer.toUnsignedLong((int) length);
            return Optional.of(Duration.ofSeconds(length / perSecond, length % perSecond * 1_000_000_000L / perSecond));
        } catch (EOFException cut) {
            return Optional.empty();
        }
    }

    /** 지금 자리부터 {@code end} 까지에서 그 이름의 상자를 찾아 속으로 들어간다. @return 상자의 끝. 없으면 -1 */
    private static long enter(RandomAccessFile source, int type, long end) throws IOException {
        for (int seen = 0; seen < MAX_BOXES && end - source.getFilePointer() >= 8; seen++) {
            long start = source.getFilePointer();
            long size = Integer.toUnsignedLong(source.readInt());
            int name = source.readInt();
            if (size == 1) {
                size = source.readLong();
            } else if (size == 0) {
                size = end - start;
            }
            if (size < source.getFilePointer() - start || size > end - start) {
                return -1;
            }
            if (name == type) {
                return start + size;
            }
            source.seek(start + size);
        }
        return -1;
    }
}
