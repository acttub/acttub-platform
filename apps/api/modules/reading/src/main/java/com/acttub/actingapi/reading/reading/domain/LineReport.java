package com.acttub.actingapi.reading.reading.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 진행 저장에 실린 한 줄 (reading.session). 말한 것을 보내면 서버가 정하고, 옛 앱·웹은 결과를 정해 보낸다. */
public sealed interface LineReport {
    UUID lineId();

    /** 줄마다 마지막 것 하나만, 처음 나타난 순서로. */
    static List<LineReport> lastOfEachLine(List<LineReport> reports) {
        Map<UUID, LineReport> byLine = new LinkedHashMap<>();
        reports.forEach(report -> byLine.put(report.lineId(), report));
        return List.copyOf(byLine.values());
    }

    record Said(UUID lineId, String said) implements LineReport {
    }

    record Reported(UUID lineId, String outcome, int misses) implements LineReport {
    }
}
