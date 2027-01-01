package com.acttub.actingapi.integration.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import com.acttub.actingapi.platform.json.LenientJson;

/** 모델 출력 JSON 은 객체 하나여야 하고, 키가 겹치거나 뒤에 남는 글이 있으면 받지 않는다. */
class StructuredJsonTest {

    @Test
    void parsesASingleObject() {
        assertThat(LenientJson.asText(StructuredJson.parse(" {\"chunk_id\":\"c1\"} ").path("chunk_id"))).isEqualTo("c1");
    }

    @Test
    void unfencedStripsOnlyAWrappingCodeFence() {
        assertThat(StructuredJson.unfenced("```json\n{\"a\":1}\n```")).isEqualTo("{\"a\":1}");
        assertThat(StructuredJson.unfenced("```{}```")).isEqualTo("{}");
        assertThat(StructuredJson.unfenced(" {\"a\":1} ")).isEqualTo("{\"a\":1}");
        assertThat(StructuredJson.unfenced("```JSON\n{\"a\":1}\n``` 이렇게 정리했어요")).isEqualTo("{\"a\":1}");
        assertThat(StructuredJson.unfenced("```json {\"a\":\"``` 안\"}")).as("닫는 울타리가 없다").isEqualTo("{\"a\":\"``` 안\"}");
        assertThat(StructuredJson.unfenced("{\"a\":\"``` 안\"}")).isEqualTo("{\"a\":\"``` 안\"}");
        assertThat(StructuredJson.unfenced("```")).isEmpty();
        assertThat(StructuredJson.unfenced(null)).isNull();
    }

    @Test
    void missingOversizedNonObjectDuplicateOrTrailingOutputIsRejected() {
        assertThatThrownBy(() -> StructuredJson.parse(null)).hasMessage("missing or oversized JSON output");
        assertThatThrownBy(() -> StructuredJson.parse("{\"a\":\"" + "x".repeat(1_500_000) + "\"}"))
                .hasMessage("missing or oversized JSON output");
        assertThatThrownBy(() -> StructuredJson.parse("[{\"a\":1}]")).hasMessage("JSON output must be an object");
        assertThatThrownBy(() -> StructuredJson.parse("")).hasMessage("JSON output must be an object");
        assertThatThrownBy(() -> StructuredJson.parse("{\"a\":1,\"a\":2}")).hasMessage("invalid JSON output");
        assertThatThrownBy(() -> StructuredJson.parse("{\"a\":1} {\"b\":2}")).hasMessage("invalid JSON output");
    }
}
