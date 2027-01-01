package com.acttub.actingapi.reading.reading;

import static com.acttub.actingapi.reading.reading.PronMultipart.AUDIO;
import static com.acttub.actingapi.reading.reading.PronMultipart.TRICKY;
import static com.acttub.actingapi.reading.reading.PronMultipart.assertParts;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.ReadingVoiceMaterial.Clip;
import com.acttub.actingapi.support.LocalHttp;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

class HttpRecordingSoundsWireBytesTest {
    @RegisterExtension
    static final WireMockExtension server = LocalHttp.server();

    private HttpRecordingSounds sounds() {
        server.stubFor(post("/measure").willReturn(okJson("{\"measured\":false}")));
        return new HttpRecordingSounds(server.baseUrl(), new ObjectMapper());
    }

    @Test
    @DisplayName("줄 녹음마다 소리 파트, 글 파트 순서로 보내고 형식을 모르면 audio/mp4, 글이 없으면 빈 글을 싣는다")
    void clipBodies(@TempDir Path dir) throws IOException {
        Path audio = Files.write(dir.resolve("clip"), AUDIO);
        Map<Clip, Path> files = new LinkedHashMap<>();
        files.put(new Clip(1, "녹음 1", UUID.fromString("00000000-0000-0000-0000-000000000001"), "clips/1", "audio/wav", TRICKY), audio);
        files.put(new Clip(2, "녹음 2", UUID.fromString("00000000-0000-0000-0000-000000000002"), "clips/2", null, null), audio);
        sounds().measure(files);

        var requests = LocalHttp.requests(server);
        assertThat(requests).hasSize(2);
        assertParts(requests.getFirst(), "line.wav", "audio/wav", TRICKY);
        assertParts(requests.getLast(), "line.m4a", "audio/mp4", "");
    }
}
