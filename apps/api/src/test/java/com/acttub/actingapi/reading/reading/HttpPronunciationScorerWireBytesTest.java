package com.acttub.actingapi.reading.reading;

import static com.acttub.actingapi.reading.reading.PronMultipart.AUDIO;
import static com.acttub.actingapi.reading.reading.PronMultipart.TRICKY;
import static com.acttub.actingapi.reading.reading.PronMultipart.assertParts;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.acttub.actingapi.support.LocalHttp;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

class HttpPronunciationScorerWireBytesTest {
    @TempDir
    Path directory;

    @RegisterExtension
    static final WireMockExtension server = LocalHttp.server();

    private HttpPronunciationScorer scorer() {
        server.stubFor(post("/score").willReturn(okJson("{}")));
        return new HttpPronunciationScorer(server.url("/"), new ObjectMapper());
    }

    @Test
    @DisplayName("wav 녹음은 소리 파트, 글 파트 순서로 보내고 소리 바이트와 글을 그대로 싣는다")
    void wavBody() throws IOException {
        Path audio = Files.write(directory.resolve("take.wav"), AUDIO);

        scorer().score(audio, "audio/wav", TRICKY);

        assertParts(LocalHttp.requests(server).getFirst(), "line.wav", "audio/wav", TRICKY);
    }

    @Test
    @DisplayName("형식을 모르는 녹음은 audio/mp4 와 m4a 이름으로 보낸다")
    void unknownTypeBody() throws IOException {
        Path audio = Files.write(directory.resolve("take.m4a"), AUDIO);

        scorer().score(audio, null, "대사");

        assertParts(LocalHttp.requests(server).getFirst(), "line.m4a", "audio/mp4", "대사");
    }
}
