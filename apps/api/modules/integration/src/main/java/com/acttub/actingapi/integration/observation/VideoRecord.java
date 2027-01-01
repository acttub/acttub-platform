package com.acttub.actingapi.integration.observation;

import tools.jackson.databind.JsonNode;
import com.acttub.actingapi.platform.json.LenientJson;

/** 옛 회차의 분석에 저장된 영상 기록({@value #VERSION})을 알아보는 곳. 지금은 새로 만들지 않는다. */
public final class VideoRecord {
    public static final String VERSION = "acttub.video_record.v1";

    private VideoRecord() {
    }

    public static boolean isRecord(JsonNode value) {
        return value != null && VERSION.equals(LenientJson.asText(value.path("schema_version")));
    }
}
