package com.acttub.actingapi.reading.reading.adapter.db;

import java.util.UUID;

import com.acttub.actingapi.reading.reading.domain.PronunciationRules.MarkedLine;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.json.JsonMapper;

/**
 * 저장해 앱에 그대로 주는 발음 보고서 JSON 의 모양. 규칙(domain)은 Jackson 을 모르므로, 이름이 다른 칸 하나({@code line_id})를 여기서
 * 붙인다.
 */
public final class PronunciationReportJson {
    private PronunciationReportJson() {
    }

    /** {@code base} 의 설정에 보고서의 칸 이름을 더한 것. */
    public static JsonMapper mapper(JsonMapper base) {
        return base.rebuild().addMixIn(MarkedLine.class, LineIdName.class).build();
    }

    /** 줄 id 를 모르면 칸을 적지 않는다. */
    private interface LineIdName {
        @JsonProperty("line_id")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID lineId();
    }
}
