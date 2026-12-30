package com.acttub.actingapi.integration.media;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/** 소리 트랙은 있지만 표본이 하나도 없는 mp4. ffmpeg 는 이런 파일을 만들어 주지 않아 소리가 든 mp4 의 표본 표를 비운다. */
final class EmptySoundTrack {
    private static final Set<String> PATH = Set.of("moov", "trak", "mdia", "minf", "stbl");

    private EmptySoundTrack() {
    }

    static Path of(Path withSound, Path target) throws Exception {
        ByteBuffer file = ByteBuffer.wrap(Files.readAllBytes(withSound));
        empty(file, 0, file.limit(), false);
        return Files.write(target, file.array());
    }

    /** @return 이 자리까지의 트랙이 소리인가. 트랙의 종류({@code hdlr})는 표본 표보다 앞에 있다 */
    private static boolean empty(ByteBuffer file, int from, int to, boolean sound) {
        for (int box = from; box + 8 <= to; box += file.getInt(box)) {
            int body = box + 8;
            int end = box + file.getInt(box);
            String type = text(file, box + 4);
            if (type.equals("hdlr") && !sound) {
                sound = text(file, body + 8).equals("soun");
            } else if (PATH.contains(type)) {
                boolean found = empty(file, body, end, !type.equals("trak") && sound);
                sound = type.equals("mdia") ? found : sound;
            } else if (sound && type.equals("stsz")) {
                file.putInt(body + 4, 0).putInt(body + 8, 0);
            } else if (sound && Set.of("stts", "stsc", "stco", "co64").contains(type)) {
                file.putInt(body + 4, 0);
            }
        }
        return sound;
    }

    private static String text(ByteBuffer file, int at) {
        return new String(file.array(), at, 4, StandardCharsets.ISO_8859_1);
    }
}
