package com.acttub.actingapi.reading.reading.domain.script;

import java.util.ArrayList;
import java.util.List;

/**
 * 원문의 비지 않은 줄 하나와 원래 줄 번호(1부터). 줄 판정({@link SplitRows.Row})을 이 번호로 원문에 잇는다.
 */
public record NumberedLine(int no, String text) {

    /** 빈 줄을 뺀 줄에 원래 줄 번호를 붙인다. {@code \r\n} 도 줄바꿈이다. */
    public static List<NumberedLine> of(String raw) {
        List<NumberedLine> lines = new ArrayList<>();
        String[] all = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        for (int index = 0; index < all.length; index++) {
            if (!all[index].isBlank()) {
                lines.add(new NumberedLine(index + 1, all[index]));
            }
        }
        return lines;
    }
}
