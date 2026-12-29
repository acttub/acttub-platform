package com.acttub.actingapi.reading.reading;

import java.util.UUID;

import com.acttub.actingapi.reading.reading.PronunciationRules.MarkedLine;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * 발음 보고서를 저장하고 앱에 보내는 JSON 형식. 순수 규칙이 Jackson에 의존하지 않도록
 * 이름이 다른 {@code line_id}를 여기서 지정한다.
 */
final class PronunciationReportJson {
    private PronunciationReportJson() {
    }

    /** {@code base} 의 설정에 보고서의 칸 이름을 더한 것. */
    public static JsonMapper mapper(JsonMapper base) {
        return base.rebuild().propertyNamingStrategy(PropertyNamingStrategies.LOWER_CAMEL_CASE)
                .addMixIn(MarkedLine.class, LineIdName.class).build();
    }

    /** 줄 id 를 모르면 칸을 적지 않는다. */
    private interface LineIdName {
        @JsonProperty("line_id")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        UUID lineId();
    }
}
