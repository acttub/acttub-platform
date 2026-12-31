package com.acttub.actingapi.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 커밋된 API 문서와 대조한다. {@code UPDATE_OPENAPI_SNAPSHOT=1} 이면 파일을 다시 쓰고 일부러 실패한다. */
public final class OpenApiSnapshot {

    private OpenApiSnapshot() {
    }

    public static void assertMatches(Path snapshot, JsonNode document) throws IOException {
        String actual = new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(document) + "\n";
        if ("1".equals(System.getenv("UPDATE_OPENAPI_SNAPSHOT"))) {
            Files.writeString(snapshot, actual);
            fail("스냅샷을 다시 떴다 (%s). diff 를 확인하고 커밋한 뒤 이 변수 없이 다시 돌려라.", snapshot.toAbsolutePath());
        }
        assertThat(snapshot).as("스냅샷이 없다. UPDATE_OPENAPI_SNAPSHOT=1 로 먼저 뜬다").exists();
        assertThat(actual)
                .as("springdoc 산출물이 %s 와 달라졌다. 의도한 계약 변경이면 스냅샷을 갱신하라", snapshot)
                .isEqualTo(Files.readString(snapshot));
    }
}
