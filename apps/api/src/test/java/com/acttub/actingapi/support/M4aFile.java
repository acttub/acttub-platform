package com.acttub.actingapi.support;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** 길이가 적힌 m4a 의 머리만 흉내 낸 파일. 소리 자리는 0 으로 채운다. */
public final class M4aFile {
    private static final int FTYP = 16;
    private static final int MVHD = 108;

    private M4aFile() {
    }

    /** @param size 파일 전체의 바이트 수 */
    public static byte[] of(Duration length, int size) {
        ByteBuffer file = ByteBuffer.allocate(size);
        name(file.putInt(FTYP), "ftyp");
        name(file, "M4A ").putInt(0);
        name(file.putInt(8 + MVHD), "moov");
        name(file.putInt(MVHD), "mvhd").putInt(0).putInt(0).putInt(0).putInt(1_000).putInt((int) length.toMillis());
        file.position(FTYP + 8 + MVHD);
        name(file.putInt(size - file.position()), "mdat");
        return file.array();
    }

    private static ByteBuffer name(ByteBuffer file, String type) {
        return file.put(type.getBytes(StandardCharsets.US_ASCII));
    }
}
